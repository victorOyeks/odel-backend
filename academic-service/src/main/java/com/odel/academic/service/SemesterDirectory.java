package com.odel.academic.service;

import com.odel.academic.dto.SemesterInternalDtos.Semesters;
import com.odel.academic.dto.SemesterInternalDtos.SemesterItem;
import com.odel.academic.dto.SemesterInternalDtos.Window;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Semester;
import com.odel.academic.repository.SemesterRepository;
import com.odel.academic.repository.SessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Semesters with their session's name, and the current one: the active session's first semester not yet ended, else its last. */
@Service
public class SemesterDirectory {
    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private final SessionRepository sessions;
    private final SemesterRepository semesters;
    private final Clock clock;

    public SemesterDirectory(SessionRepository sessions, SemesterRepository semesters, Clock clock) {
        this.sessions = sessions;
        this.semesters = semesters;
        this.clock = clock;
    }

    public static String name(int number) {
        return number == 1 ? "1st semester" : number == 2 ? "2nd semester" : number + "th semester";
    }

    /** Every semester, newest session first, and the current one (the active session's first semester that is neither closed nor ended). */
    @Transactional(readOnly = true)
    public Semesters all() {
        List<AcademicSession> all = sessions.newestFirst();
        Map<UUID, List<Semester>> bySession = semesters.findBySessionIdIn(all.stream().map(AcademicSession::getId).toList()).stream()
                .collect(Collectors.groupingBy(Semester::getSessionId));
        List<SemesterItem> items = new ArrayList<>();
        AcademicSession active = null;
        UUID current = null;
        LocalDate today = LocalDate.now(clock.withZone(LAGOS));
        for (AcademicSession session : all) {
            List<Semester> sessionSemesters = new ArrayList<>(bySession.getOrDefault(session.getId(), List.of()));
            sessionSemesters.sort(Comparator.comparingInt(Semester::getNumber));
            for (Semester semester : sessionSemesters) {
                items.add(item(session, semester));
            }
            if (session.getStatus() == AcademicSession.Status.ACTIVE && !sessionSemesters.isEmpty()) {
                active = session;
                current = currentOf(sessionSemesters, today).getId();
            }
        }
        UUID activeId = null;
        if (active != null) {
            activeId = active.getId();
        }
        return new Semesters(activeId, current, items);
    }

    /** The first semester that is not closed and has not ended; else the last one. */
    static Semester currentOf(List<Semester> sortedSemesters, LocalDate today) {
        for (Semester semester : sortedSemesters) {
            boolean ended = semester.getEndsOn() != null && semester.getEndsOn().isBefore(today);
            if (!semester.closed() && !ended) {
                return semester;
            }
        }
        return sortedSemesters.get(sortedSemesters.size() - 1);
    }

    private static SemesterItem item(AcademicSession session, Semester semester) {
        Window window = new Window(semester.getRegOpensOn(), semester.getRegClosesOn(), semester.getLateRegClosesOn());
        boolean openForPayment = semester.getNumber() == 1 || semester.getOpenedAt() != null;
        return new SemesterItem(
                semester.getId(),
                session.getId(),
                session.getName(),
                session.getStatus().name(),
                semester.getNumber(),
                name(semester.getNumber()),
                session.getName() + " · " + name(semester.getNumber()),
                semester.getStartsOn(),
                semester.getEndsOn(),
                window,
                semester.getStatus().name(),
                openForPayment);
    }
}
