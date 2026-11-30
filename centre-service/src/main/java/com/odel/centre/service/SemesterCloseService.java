package com.odel.centre.service;

import com.odel.centre.entity.CentreSession;
import com.odel.centre.repository.SessionRepository;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * B11: when the ODeL director closes a semester, its centre tutorials after the close are cancelled (paper-exam sittings are left
 * to the exam officer). academic-service tells the students in its one "semester closed" message, so no message goes from here.
 */
@Service
public class SemesterCloseService {
    public record Upcoming(int tutorials, List<String> centres) {}

    public record CancelIn(Instant after, String reason) {}

    public record Cancelled(int cancelled) {}

    private final SessionRepository sessions;
    private final AuditService audit;
    private final Clock clock;

    public SemesterCloseService(SessionRepository sessions, AuditService audit, Clock clock) {
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    /** How many scheduled tutorials of the semester start after the given time, and at which centres. */
    @Transactional(readOnly = true)
    public Upcoming upcoming(UUID semesterId, Instant after) {
        List<CentreSession> found = sessions.tutorialsAfter(semesterId, after);
        Set<String> centres = new TreeSet<>();
        for (CentreSession session : found) {
            centres.add(session.getCentreName());
        }
        return new Upcoming(found.size(), new ArrayList<>(centres));
    }

    /** Cancels every scheduled tutorial of the semester after the given time; a second call finds none. */
    @Transactional
    public Cancelled cancelAfter(UUID semesterId, CancelIn in) {
        List<CentreSession> found = sessions.tutorialsAfter(semesterId, in.after());
        Instant now = clock.instant();
        for (CentreSession session : found) {
            session.setStatus(CentreSession.Status.CANCELLED);
            session.setCancelReason(in.reason());
            session.setCheckInOpen(false);
            session.setUpdatedAt(now);
        }
        if (!found.isEmpty()) {
            String summary = found.size() + " tutorials after the semester close cancelled";
            audit.record(new AuditService.Entry(TenantContext.require(), AuditService.Actor.SYSTEM, "CENTRE_SESSIONS_CANCELLED_AT_CLOSE",
                    "CENTRE_SESSION", semesterId, summary, null, Map.of("tutorials", found.size())));
        }
        return new Cancelled(found.size());
    }
}
