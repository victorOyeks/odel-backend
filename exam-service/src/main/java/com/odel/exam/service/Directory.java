package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.PeerDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/** Semesters, the courses taught in them with their lecturer and exam officer (academic-service), and class lists (registration-service). */
@Service
public class Directory {
    private final PeerClient peers;

    public Directory(PeerClient peers) {
        this.peers = peers;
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

    /** Every course taught in the session with its staff. */
    public List<TaughtCourse> taught(UUID sessionId) {
        Teaching t = peers.teaching(sessionId);
        if (t == null || t.items() == null) return List.of();
        return t.items().stream().sorted(Comparator.comparing(x -> x.course().code())).toList();
    }

    /** The courses of that semester (by their catalogue semester number). */
    public List<TaughtCourse> courses(SemesterItem sem) {
        return taught(sem.sessionId()).stream().filter(x -> x.course().semester() == sem.number()).toList();
    }

    public TaughtCourse course(UUID sessionId, UUID courseId) {
        for (TaughtCourse x : taught(sessionId)) if (x.course().id().equals(courseId)) return x;
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that course this session.");
    }

    /** The course in the current session (banks are per course, their staff come from the current session's Staffing). */
    public TaughtCourse currentCourse(UUID courseId) {
        return course(require(null).sessionId(), courseId);
    }

    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        return peers.classList(courseId, semesterId);
    }

    public static String semesterLabel(SemesterItem s) {
        return s.label() != null ? s.label() : s.sessionName() + " · " + (s.number() == 1 ? "1st" : s.number() == 2 ? "2nd" : s.number() + "th") + " semester";
    }
}
