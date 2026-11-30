package com.odel.support.client;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import com.odel.common.internal.InternalClient.Service;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.config.SupportProperties;
import com.odel.support.dto.PeerDtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * support-service → the other services: semesters, coordinators, who teaches and facilitates what, courses (academic); the student
 * record (student); registered courses and class lists (registration); activity (reporting); names and staff lists (identity); the
 * university's name and portal (tenant); messages (notification, and centre-service for the facilitator's messages). Short caches
 * per university, at most 5,000 entries.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private static final int CACHE_LIMIT = 5000;

    private final InternalClient internal;
    private final SupportProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, SupportProperties props) {
        this.internal = internal;
        this.props = props;
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, long millis, Supplier<T> load) {
        String fullKey = TenantContext.current() + "|" + key;
        Cached found = cache.get(fullKey);
        if (found != null && System.currentTimeMillis() - found.at() < millis) {
            return (T) found.value();
        }
        T value = load.get();
        if (cache.size() > CACHE_LIMIT) {
            cache.clear();
        }
        cache.put(fullKey, new Cached(value, System.currentTimeMillis()));
        return value;
    }

    // ---- academic

    public Semesters semesters() {
        return cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
    }

    /** Every centre with its coordinator this session (null when none). Two seconds only: a replaced coordinator loses it at once. */
    public List<CentreCoordinator> coordinators() {
        Coordinators found = cached("coordinators", 2_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/coordinators", Coordinators.class));
        if (found == null || found.items() == null) {
            return List.of();
        }
        return found.items();
    }

    public Teaching teaching(UUID sessionId) {
        return cached("teaching" + sessionId, 10_000,
                () -> internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class));
    }

    public Optional<CourseInfo> course(UUID courseId) {
        Courses found = cached("course" + courseId, 60_000,
                () -> internal.get(Service.ACADEMIC, "/internal/academic/courses?ids=" + courseId, Courses.class));
        if (found == null || found.items() == null) {
            return Optional.empty();
        }
        for (CourseInfo course : found.items()) {
            if (courseId.equals(course.id())) {
                return Optional.of(course);
            }
        }
        return Optional.empty();
    }

    // ---- student

    /** The student record of a signed-in student, or 403 when there is none. */
    public StudentRef studentByUser(UUID userId) {
        try {
            return cached("byUser" + userId, 60_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
        } catch (ApiException e) {
            if (e.status() == HttpStatus.NOT_FOUND) {
                throw new ApiException(HttpStatus.FORBIDDEN, "no_student_record", "We could not find your student record. Contact your study centre.");
            }
            throw e;
        }
    }

    // ---- registration

    public StudentCourses studentCourses(UUID studentId, UUID semesterId) {
        return cached("regs" + studentId + semesterId, 30_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/students/" + studentId + "/courses?semesterId=" + semesterId, StudentCourses.class));
    }

    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents found = cached("class" + courseId + semesterId, 30_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/courses/" + courseId + "/students?semesterId=" + semesterId, CourseStudents.class));
        if (found == null || found.items() == null) {
            return List.of();
        }
        return found.items();
    }

    // ---- reporting (unreachable = no activity known; the screen says so)

    public Optional<Activity> activity(UUID centreId) {
        try {
            Activity found = cached("activity" + centreId, 60_000, () -> internal.getAt(props.reportingUrl(),
                    "/internal/reporting/activity/students?centreId=" + centreId, Activity.class));
            return Optional.ofNullable(found);
        } catch (RuntimeException e) {
            log.warn("Activity not read for centre {}: {}", centreId, e.getMessage());
            return Optional.empty();
        }
    }

    // ---- centre (the facilitator's message is a centre message)

    public Map<String, Object> sendGroupMessage(UUID centreId, GroupMessageIn message) {
        return internal.postAt(props.centreUrl(), "/internal/centre/centres/" + centreId + "/messages", message, mapType());
    }

    public Map<String, Object> centreMessage(UUID messageId) {
        return internal.getAt(props.centreUrl(), "/internal/centre/messages/" + messageId, mapType());
    }

    @SuppressWarnings("unchecked")
    private static Class<Map<String, Object>> mapType() {
        return (Class<Map<String, Object>>) (Class<?>) Map.class;
    }

    // ---- identity

    public UserView user(UUID userId) {
        return cached("user" + userId, 300_000, () -> internal.get(Service.IDENTITY, "/internal/users/" + userId, UserView.class));
    }

    /** The person's name, or null when identity-service does not know them. */
    public String name(UUID userId) {
        try {
            UserView found = user(userId);
            if (found == null) {
                return null;
            }
            return found.fullName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Active and invited staff with a role in the current university (or on the platform, run as the platform tenant). */
    public List<StaffMember> staff(String role) {
        List<StaffMember> found = cached("staff" + role, 10_000, () -> internal.get(Service.IDENTITY, "/internal/staff?role=" + role,
                new ParameterizedTypeReference<List<StaffMember>>() {}));
        List<StaffMember> working = new ArrayList<>();
        if (found == null) {
            return working;
        }
        for (StaffMember member : found) {
            if (!"SUSPENDED".equalsIgnoreCase(member.status())) {
                working.add(member);
            }
        }
        return working;
    }

    // ---- tenant

    public TenantView tenant(UUID tenantId) {
        return cached("tenant" + tenantId, 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + tenantId, TenantView.class));
    }

    public TenantLook look() {
        try {
            TenantView found = tenant(TenantContext.require());
            String colour = found.primaryColor() == null ? "#1A2368" : found.primaryColor();
            return new TenantLook(found.name(), found.shortName(), colour);
        } catch (RuntimeException e) {
            return new TenantLook("ODeL", "ODeL", "#1A2368");
        }
    }

    /** The university's portal address without a trailing slash, or "" when unknown. */
    public String portal() {
        try {
            TenantView found = tenant(TenantContext.require());
            if (found.portalUrl() == null) {
                return "";
            }
            return found.portalUrl().replaceAll("/+$", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** The university's name for the platform team's queue; "A university" when tenant-service cannot say. */
    public String universityName(UUID tenantId) {
        try {
            TenantView found = tenant(tenantId);
            return found.name();
        } catch (RuntimeException e) {
            return "A university";
        }
    }

    // ---- notification: a failure is logged, never fatal (the change itself is already saved)

    public void sendAll(List<Message> messages) {
        for (int from = 0; from < messages.size(); from += 500) {
            List<Message> chunk = messages.subList(from, Math.min(messages.size(), from + 500));
            try {
                internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(chunk), BulkResponse.class);
            } catch (RuntimeException e) {
                log.warn("{} messages not queued: {}", chunk.size(), e.getMessage());
            }
        }
    }
}
