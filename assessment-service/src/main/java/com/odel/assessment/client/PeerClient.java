package com.odel.assessment.client;

import com.odel.assessment.config.AssessmentProperties;
import com.odel.assessment.dto.PeerDtos.*;
import com.odel.common.internal.InternalClient;
import com.odel.common.internal.InternalClient.Service;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * assessment-service → the other services: semesters, who teaches each course and where courses belong (academic), class lists and
 * a student's courses (registration), students (student), names and HODs (identity), the university (tenant), messages
 * (notification) and the coursework hook (results). Short caches per university, at most 5,000 entries.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private static final int CACHE_LIMIT = 5000;
    private final InternalClient internal;
    private final AssessmentProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, AssessmentProperties props) {
        this.internal = internal;
        this.props = props;
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, long milliseconds, Supplier<T> load) {
        String fullKey = TenantContext.current() + "|" + key;
        Cached hit = cache.get(fullKey);
        if (hit != null && System.currentTimeMillis() - hit.at() < milliseconds) {
            return (T) hit.value();
        }
        T value = load.get();
        if (cache.size() > CACHE_LIMIT) {
            cache.clear();
        }
        cache.put(fullKey, new Cached(value, System.currentTimeMillis()));
        return value;
    }

    // ---- academic
    /** Kept 30 seconds once a semester is running; "none running yet" is never kept, so a new session shows at once. */
    public Semesters semesters() {
        Semesters semesters = cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
        if (semesters == null || semesters.currentSemesterId() == null) {
            cache.remove(TenantContext.current() + "|semesters");
        }
        return semesters;
    }

    /** Who lectures and facilitates every course of the session; five seconds so a Staffing change shows quickly. */
    public Teaching teaching(UUID sessionId) {
        return cached("teaching" + sessionId, 5_000,
                () -> internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class));
    }

    public Grading grading(UUID sessionId) {
        return cached("grading" + sessionId, 30_000,
                () -> internal.get(Service.ACADEMIC, "/internal/academic/grading?sessionId=" + sessionId, Grading.class));
    }

    public List<CentreRef> centres() {
        Reference reference = cached("reference", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/reference", Reference.class));
        if (reference == null || reference.centres() == null) {
            return List.of();
        }
        return reference.centres();
    }

    // ---- registration
    /** The students registered for a course this semester, with their centre (cached 15 seconds: lists page through it). */
    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents students = cached("class" + courseId + semesterId, 15_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/courses/" + courseId + "/students?semesterId=" + semesterId, CourseStudents.class));
        if (students == null || students.items() == null) {
            return List.of();
        }
        return students.items();
    }

    public StudentCourses studentCourses(UUID studentId, UUID semesterId) {
        return cached("courses" + studentId + semesterId, 15_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/students/" + studentId + "/courses?semesterId=" + semesterId, StudentCourses.class));
    }

    // ---- student
    public StudentRef studentByUser(UUID userId) {
        return cached("byUser" + userId, 60_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
    }

    /** Every student of the university by id (for emails); one cached call. */
    public Map<UUID, StudentRef> roster() {
        return cached("roster", 60_000, () -> {
            Roster roster = internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class);
            Map<UUID, StudentRef> byId = new HashMap<>();
            if (roster == null || roster.items() == null) {
                return byId;
            }
            for (StudentRef student : roster.items()) {
                byId.put(student.id(), student);
            }
            return byId;
        });
    }

    // ---- identity
    public StaffView user(UUID userId) {
        return cached("user" + userId, 300_000, () -> internal.get(Service.IDENTITY, "/internal/users/" + userId, StaffView.class));
    }

    /** A staff member's name, or null when it cannot be read. */
    public String name(UUID userId) {
        if (userId == null) {
            return null;
        }
        try {
            StaffView staff = user(userId);
            if (staff == null) {
                return null;
            }
            return staff.fullName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    public List<StaffMember> staff(String role) {
        List<StaffMember> list = cached("staff" + role, 5_000, () -> internal.get(Service.IDENTITY, "/internal/staff?role=" + role,
                new ParameterizedTypeReference<List<StaffMember>>() {}));
        if (list == null) {
            return List.of();
        }
        return list;
    }

    // ---- tenant
    public TenantView tenant() {
        return cached("tenant", 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + TenantContext.require(), TenantView.class));
    }

    // ---- results (B6 hook)
    public CaApplied sendCa(CaIn in) {
        return internal.putAt(props.resultsUrl(), "/internal/results/ca", in, CaApplied.class);
    }

    // ---- notification: a failure is logged, never fatal
    public void sendAll(List<Message> messages) {
        if (messages.isEmpty()) {
            return;
        }
        try {
            for (int from = 0; from < messages.size(); from += 500) {
                List<Message> chunk = messages.subList(from, Math.min(messages.size(), from + 500));
                internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(chunk), BulkResponse.class);
            }
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
        }
    }
}
