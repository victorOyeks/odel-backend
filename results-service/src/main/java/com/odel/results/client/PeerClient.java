package com.odel.results.client;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import com.odel.common.internal.InternalClient.Service;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.config.ResultsProperties;
import com.odel.results.dto.PeerDtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * results-service → the other services: semesters, teaching staff, grading rules and structure (academic), class lists and carry-overs
 * (registration), exam scores (exam), students (student), staff and their role scopes (identity), the university (tenant) and messages
 * (notification). Short caches per university.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private final InternalClient internal;
    private final ResultsProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, ResultsProperties props) {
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

    /** Forget cached answers that a person may just have changed elsewhere (a matric number before a portal retry). */
    public void forget(String key) {
        cache.remove(TenantContext.current() + "|" + key);
    }

    // ---- academic
    public Semesters semesters() {
        Semesters s = cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
        if (s == null || s.items() == null || s.items().isEmpty()) cache.remove(TenantContext.current() + "|semesters");
        return s;
    }

    public Teaching teaching(UUID sessionId) {
        return cached("teaching" + sessionId, 5_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class));
    }

    /** The grading rules in force for the session and the structure (never copied here, read each time with a short cache). */
    public GradingInForce grading(UUID sessionId) {
        return cached("grading" + sessionId, 10_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/grading?sessionId=" + sessionId, GradingInForce.class));
    }

    // ---- registration
    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents c = cached("class" + courseId + semesterId, 10_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/courses/" + courseId + "/students?semesterId=" + semesterId, CourseStudents.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    /** Failed courses become carry-overs, passes clear them. A failure is logged and never stops publishing. */
    public void carryOvers(FromResults in) {
        if (in.items().isEmpty()) return;
        try {
            internal.postAt(props.registrationUrl(), "/internal/registration/carry-overs/from-results", in, FromResultsDone.class);
        } catch (RuntimeException e) {
            log.warn("Carry-overs not handed to registration-service: {}", e.getMessage());
        }
    }

    // ---- exam
    /** exam-service's results for a course; an exam-service that is not running answers "no scores yet". */
    public List<ExamResult> examResults(UUID courseId, UUID semesterId) {
        try {
            ExamResults r = internal.getAt(props.examUrl(), "/internal/exam/results?courseId=" + courseId + "&semesterId=" + semesterId, ExamResults.class);
            return r == null || r.items() == null ? List.of() : r.items();
        } catch (ApiException e) {
            if (e.status().value() == 503) log.warn("exam-service unreachable: {}", e.getMessage());
            return List.of();
        }
    }

    // ---- student
    public List<StudentRef> roster() {
        Roster r = cached("roster", 10_000, () -> internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class));
        return r == null || r.items() == null ? List.of() : r.items();
    }

    public StudentRef studentByUser(UUID userId) {
        return cached("byUser" + userId, 30_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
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

    /** Staff holding a role, with their scopes (HOD → departments, DEAN → faculties). Kept a few seconds. */
    public List<StaffMember> staff(String role) {
        List<StaffMember> l = cached("staff" + role, 5_000, () -> internal.get(Service.IDENTITY, "/internal/staff?role=" + role,
                new ParameterizedTypeReference<List<StaffMember>>() {}));
        return l == null ? List.of() : l;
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
            for (int i = 0; i < messages.size(); i += 500) {
                internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(messages.subList(i, Math.min(messages.size(), i + 500))), Map.class);
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
            return false;
        }
    }
}
