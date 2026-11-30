package com.odel.live.service;

import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.live.config.LiveClock;
import com.odel.live.entity.LiveClass;
import com.odel.live.repository.ClassRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * B11: when the ODeL director closes a semester, its live classes after the close are cancelled. academic-service tells the students
 * in its one "semester closed" message, so no message goes from here.
 */
@Service
public class SemesterCloseService {
    public record Upcoming(int classes, List<String> courses) {}

    public record CancelIn(Instant after, String message, String byName) {}

    public record Cancelled(int cancelled) {}

    private final ClassRepository classes;
    private final AuditService audit;
    private final LiveClock clock;

    public SemesterCloseService(ClassRepository classes, AuditService audit, LiveClock clock) {
        this.classes = classes;
        this.audit = audit;
        this.clock = clock;
    }

    /** How many scheduled classes of the semester start after the given time, and their course codes. */
    @Transactional(readOnly = true)
    public Upcoming upcoming(UUID semesterId, Instant after) {
        List<LiveClass> found = classes.scheduledAfter(semesterId, after);
        Set<String> courses = new TreeSet<>();
        for (LiveClass liveClass : found) {
            courses.add(liveClass.getCourseCode());
        }
        return new Upcoming(found.size(), new ArrayList<>(courses));
    }

    /** Cancels every scheduled class of the semester that starts after the given time; a second call finds none. */
    @Transactional
    public Cancelled cancelAfter(UUID semesterId, CancelIn in) {
        List<LiveClass> found = classes.scheduledAfter(semesterId, in.after());
        Instant now = clock.now();
        for (LiveClass liveClass : found) {
            liveClass.setStatus(LiveClass.Status.CANCELLED);
            liveClass.setCancelledAt(now);
            liveClass.setCancelledByName(in.byName());
            liveClass.setCancelMessage(in.message());
            liveClass.setUpdatedAt(now);
        }
        if (!found.isEmpty()) {
            String summary = found.size() + " live classes after the semester close cancelled";
            audit.record(new AuditService.Entry(TenantContext.require(), AuditService.Actor.SYSTEM, "LIVE_CLASSES_CANCELLED_AT_CLOSE", "LIVE",
                    semesterId, summary, null, Map.of("classes", found.size())));
        }
        return new Cancelled(found.size());
    }
}
