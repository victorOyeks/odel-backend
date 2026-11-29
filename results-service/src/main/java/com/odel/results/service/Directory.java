package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Semesters, taught courses, grading rules and structure (academic-service), class lists (registration) and students (student-service). */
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

    public static String label(SemesterItem s) {
        return s.label() != null ? s.label() : s.sessionName() + " · " + Labels.semesterOrdinal(s.number()) + " semester";
    }

    public static String label(String sessionName, int number) {
        return sessionName + " · " + Labels.semesterOrdinal(number) + " semester";
    }

    /** The courses of the semester (by their catalogue semester number) with their staff. */
    public List<TaughtCourse> courses(SemesterItem sem) {
        Teaching t = peers.teaching(sem.sessionId());
        if (t == null || t.items() == null) return List.of();
        return t.items().stream().filter(x -> x.course().semester() == sem.number()).sorted(Comparator.comparing(x -> x.course().code())).toList();
    }

    public Optional<TaughtCourse> course(SemesterItem sem, UUID courseId) {
        return courses(sem).stream().filter(c -> c.course().id().equals(courseId)).findFirst();
    }

    public GradingInForce grading(UUID sessionId) {
        GradingInForce g = peers.grading(sessionId);
        if (g == null) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable", "Part of the platform is restarting. Try again in a minute.");
        return g;
    }

    /** The rules a student of this programme is graded by (the programme's own, else the default). */
    public static Rules rulesFor(GradingInForce g, UUID programmeId) {
        if (programmeId != null && g.programmes() != null) {
            for (ProgrammeRules p : g.programmes()) if (p.id().equals(programmeId)) return p.rules();
        }
        return g.defaultRules();
    }

    public static ProgrammeRules programme(GradingInForce g, UUID programmeId) {
        if (programmeId == null || g.programmes() == null) return null;
        for (ProgrammeRules p : g.programmes()) if (p.id().equals(programmeId)) return p;
        return null;
    }

    public static UUID departmentOf(GradingInForce g, UUID courseId) {
        if (g.courses() == null) return null;
        for (CourseHome c : g.courses()) if (c.id().equals(courseId)) return c.departmentId();
        return null;
    }

    public static Map<UUID, DepartmentRef> departments(GradingInForce g) {
        return g.departments() == null ? Map.of() : g.departments().stream().collect(Collectors.toMap(DepartmentRef::id, Function.identity()));
    }

    public static Map<UUID, FacultyRef> faculties(GradingInForce g) {
        return g.faculties() == null ? Map.of() : g.faculties().stream().collect(Collectors.toMap(FacultyRef::id, Function.identity()));
    }

    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        return peers.classList(courseId, semesterId);
    }

    public Map<UUID, StudentRef> roster() {
        Map<UUID, StudentRef> m = new HashMap<>();
        for (StudentRef s : peers.roster()) m.put(s.id(), s);
        return m;
    }

    public StudentRef me(UUID userId) {
        try {
            return peers.studentByUser(userId);
        } catch (ApiException e) {
            if (e.status().value() == 404) throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Results are for students. Sign in with your student account.");
            throw e;
        }
    }
}
