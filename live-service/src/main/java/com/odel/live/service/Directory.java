package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.live.client.PeerClient;
import com.odel.live.config.LiveClock;
import com.odel.live.dto.PeerDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/** Semesters, the courses taught in them and their staff (academic-service), and the class list of a course (registration-service). */
@Service
public class Directory {
    private final PeerClient peers;
    private final LiveClock clock;

    public Directory(PeerClient peers, LiveClock clock) {
        this.peers = peers;
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.now(), Labels.LAGOS);
    }

    public List<SemesterItem> semesters() {
        Semesters s = peers.semesters();
        return s == null || s.items() == null ? List.of() : s.items();
    }

    public SemesterItem semester(UUID id) {
        return semesters().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that semester."));
    }

    /** The given semester, else the current one, else the first; null when no session is set up. */
    public SemesterItem pick(UUID semesterId) {
        if (semesterId != null) return semester(semesterId);
        Semesters s = peers.semesters();
        if (s == null || s.items() == null || s.items().isEmpty()) return null;
        if (s.currentSemesterId() != null) {
            Optional<SemesterItem> cur = s.items().stream().filter(x -> x.id().equals(s.currentSemesterId())).findFirst();
            if (cur.isPresent()) return cur.get();
        }
        return s.items().get(0);
    }

    public SemesterItem require(UUID semesterId) {
        SemesterItem s = pick(semesterId);
        if (s == null) throw new ApiException(HttpStatus.CONFLICT, "no_session", "No academic session is set up yet. Ask the ODeL office.");
        return s;
    }

    /** Every course of that semester (its number) taught in the session, with its lecturer and facilitators. */
    public List<TaughtCourse> courses(SemesterItem sem) {
        Teaching t = peers.teaching(sem.sessionId());
        if (t == null || t.items() == null) return List.of();
        return t.items().stream().filter(x -> x.course().semester() == sem.number())
                .sorted(Comparator.comparing(x -> x.course().code())).toList();
    }

    public TaughtCourse course(SemesterItem sem, UUID courseId) {
        Teaching t = peers.teaching(sem.sessionId());
        if (t != null && t.items() != null) for (TaughtCourse x : t.items()) if (x.course().id().equals(courseId)) return x;
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that course this session.");
    }

    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        return peers.classList(courseId, semesterId);
    }

    public static String semesterLabel(SemesterItem s) {
        return s.label() != null ? s.label() : s.sessionName() + " · " + (s.number() == 1 ? "1st" : s.number() == 2 ? "2nd" : s.number() + "th") + " semester";
    }
}
