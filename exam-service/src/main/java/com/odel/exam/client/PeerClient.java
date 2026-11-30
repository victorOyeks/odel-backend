package com.odel.exam.client;

import com.odel.common.internal.InternalClient;
import com.odel.common.internal.InternalClient.Service;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.config.ExamProperties;
import com.odel.exam.dto.PeerDtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * exam-service → the other services: semesters, teaching staff and exam officers (academic), class lists (registration), names
 * (identity), the university (tenant) and messages (notification). Short caches per university.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private final InternalClient internal;
    private final ExamProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, ExamProperties props) {
        this.internal = internal;
        this.props = props;
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, long ms, Supplier<T> load) {
        String k = TenantContext.current() + "|" + key;
        Cached c = cache.get(k);
        if (c != null && System.currentTimeMillis() - c.at() < ms) return (T) c.value();
        T v = load.get();
        cache.put(k, new Cached(v, System.currentTimeMillis()));
        if (cache.size() > 5000) cache.clear();
        return v;
    }

    // ---- academic
    /** An answer with no semesters is not kept: the session may be set up a moment later. */
    public Semesters semesters() {
        Semesters s = cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
        if (s == null || s.items() == null || s.items().isEmpty()) cache.remove(TenantContext.current() + "|semesters");
        return s;
    }

    /** Kept a few seconds: a change of exam officer on Staffing reaches exam-service almost at once. */
    public Teaching teaching(UUID sessionId) {
        return cached("teaching" + sessionId, 5_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class));
    }

    public Coordinators coordinators(UUID sessionId) {
        return cached("coordinators" + sessionId, 2_000,
                () -> internal.get(Service.ACADEMIC, "/internal/academic/coordinators?sessionId=" + sessionId, Coordinators.class));
    }

    // ---- registration
    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents c = cached("class" + courseId + semesterId, 15_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/courses/" + courseId + "/students?semesterId=" + semesterId, CourseStudents.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    /** B10: the courses a student is registered for in a semester (kept 15 seconds). */
    public StudentCourses registeredCourses(UUID studentId, UUID semesterId) {
        return cached("registered" + studentId + semesterId, 15_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/students/" + studentId + "/courses?semesterId=" + semesterId, StudentCourses.class));
    }

    // ---- student
    /** B10: the signed-in student's record (kept a minute). */
    public StudentRef studentByUser(UUID userId) {
        return cached("student" + userId, 60_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
    }

    public List<StudentRef> roster() {
        Roster r = cached("roster", 30_000, () -> internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class));
        return r == null || r.items() == null ? List.of() : r.items();
    }

    // ---- identity
    public StaffView user(UUID userId) {
        return cached("user" + userId, 300_000, () -> internal.get(Service.IDENTITY, "/internal/users/" + userId, StaffView.class));
    }

    public String name(UUID userId) {
        if (userId == null) return null;
        try {
            StaffView s = user(userId);
            return s == null ? null : s.fullName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- tenant
    public TenantView tenant() {
        return cached("tenant", 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + TenantContext.require(), TenantView.class));
    }

    public TenantLook look() {
        TenantView t = tenant();
        return new TenantLook(t.name(), t.shortName(), t.primaryColor() == null ? "#1A2368" : t.primaryColor());
    }

    public String portal() {
        String p = tenant().portalUrl();
        return p == null ? "" : p.replaceAll("/+$", "");
    }

    // ---- notification (a failed hand-over is logged, never fatal)
    public boolean sendAll(List<Message> messages) {
        if (messages.isEmpty()) return true;
        try {
            internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(messages), Map.class);
            return true;
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
            return false;
        }
    }
}
