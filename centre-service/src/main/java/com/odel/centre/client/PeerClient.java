package com.odel.centre.client;

import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.PeerDtos.*;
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
 * centre-service → the other services: semesters, programmes and centres, rooms, coordinators, lecturers and where courses belong
 * (academic), the roster (student), registered or not and class lists (registration), fee status (payment, never the split), rooms'
 * working computers (cbt), staff and names (identity), the university (tenant) and messages (notification). Short caches per university:
 * a centre list of 3,500 students reads each source once.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private final InternalClient internal;
    private final CentreProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, CentreProperties props) {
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
    public Semesters semesters() {
        return cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
    }

    public Reference reference() {
        return cached("reference", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/reference", Reference.class));
    }

    public List<CbtCentre> centresWithRooms() {
        CbtCentres c = cached("centres", 10_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/cbt/centres", CbtCentres.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    /** Two seconds only: a replaced centre coordinator loses the centre at once. */
    public List<CentreCoordinator> coordinators() {
        Coordinators c = cached("coordinators", 2_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/coordinators", Coordinators.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    public Teaching teaching(UUID sessionId) {
        return cached("teaching" + sessionId, 10_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class));
    }

    public Structure structure(UUID sessionId) {
        return cached("structure" + sessionId, 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/grading?sessionId=" + sessionId, Structure.class));
    }

    public Optional<CourseInfo> course(UUID courseId) {
        Courses c = cached("course" + courseId, 60_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/courses?ids=" + courseId, Courses.class));
        return c == null || c.items() == null ? Optional.empty() : c.items().stream().filter(x -> courseId.equals(x.id())).findFirst();
    }

    // ---- student
    public List<StudentRef> roster() {
        Roster r = cached("roster", 20_000, () -> internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class));
        return r == null || r.items() == null ? List.of() : r.items();
    }

    public StudentRef studentByUser(UUID userId) {
        return cached("byUser" + userId, 60_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
    }

    // ---- registration
    /** Registered or not for each student, one call for the whole centre. */
    public Map<UUID, RegStatus> registration(UUID semesterId, Collection<UUID> studentIds) {
        List<UUID> ids = new ArrayList<>(new TreeSet<>(studentIds));
        return cached("reg" + semesterId + "|" + ids.hashCode() + "|" + ids.size(), 15_000, () -> {
            Map<UUID, RegStatus> out = new HashMap<>();
            if (ids.isEmpty()) return out;
            RegStatuses r = internal.postAt(props.registrationUrl(), "/internal/registration/students/status", new RegStatusIn(semesterId, ids), RegStatuses.class);
            if (r != null && r.items() != null) for (RegStatus s : r.items()) out.put(s.studentId(), s);
            return out;
        });
    }

    public StudentCourses studentCourses(UUID studentId, UUID semesterId) {
        return internal.getAt(props.registrationUrl(), "/internal/registration/students/" + studentId + "/courses"
                + (semesterId == null ? "" : "?semesterId=" + semesterId), StudentCourses.class);
    }

    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents c = internal.getAt(props.registrationUrl(), "/internal/registration/courses/" + courseId + "/students"
                + (semesterId == null ? "" : "?semesterId=" + semesterId), CourseStudents.class);
        return c == null || c.items() == null ? List.of() : c.items();
    }

    // ---- payment
    public Map<UUID, FeeStatus> fees(UUID semesterId, Collection<UUID> studentIds) {
        List<UUID> ids = new ArrayList<>(new TreeSet<>(studentIds));
        return cached("fees" + semesterId + "|" + ids.hashCode() + "|" + ids.size(), 15_000, () -> {
            Map<UUID, FeeStatus> out = new HashMap<>();
            for (int i = 0; i < ids.size(); i += 1000) {
                FeeStatuses r = internal.post(Service.PAYMENTS, "/internal/payments/fee-status/bulk",
                        new FeeBulkIn(semesterId, ids.subList(i, Math.min(ids.size(), i + 1000))), FeeStatuses.class);
                if (r != null && r.items() != null) for (FeeStatus f : r.items()) if (f.studentId() != null) out.put(f.studentId(), f);
            }
            return out;
        });
    }

    // ---- cbt (a cbt-service that is not running answers "no rooms known")
    public Optional<CentreRooms> centreRooms(UUID centreId) {
        try {
            // Not cached: a computer put back in service shows at once on CD-01 and CD-07.
            return Optional.ofNullable(internal.getAt(props.cbtUrl(), "/internal/cbt/centres/" + centreId + "/rooms", CentreRooms.class));
        } catch (RuntimeException e) {
            log.warn("cbt-service rooms not read: {}", e.getMessage());
            return Optional.empty();
        }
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

    public List<StaffMember> staff(String role) {
        List<StaffMember> l = cached("staff" + role, 5_000, () -> internal.get(Service.IDENTITY, "/internal/staff?role=" + role,
                new ParameterizedTypeReference<List<StaffMember>>() {}));
        return l == null ? List.of() : l;
    }

    // ---- tenant
    public TenantLook look() {
        try {
            TenantView t = cached("tenant", 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + TenantContext.require(), TenantView.class));
            return new TenantLook(t.name(), t.shortName(), t.primaryColor() == null ? "#1A2368" : t.primaryColor());
        } catch (RuntimeException e) {
            return new TenantLook("Your university", "ODeL", "#1A2368");
        }
    }

    public String portal() {
        try {
            TenantView t = cached("tenant", 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + TenantContext.require(), TenantView.class));
            String p = t.portalUrl();
            return p == null ? "" : p.replaceAll("/+$", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ---- notification: the email ids in order (null where a message had no email); a failure is logged, never fatal
    public List<UUID> sendAll(List<Message> messages) {
        List<UUID> ids = new ArrayList<>();
        if (messages.isEmpty()) return ids;
        try {
            for (int i = 0; i < messages.size(); i += 500) {
                List<Message> chunk = messages.subList(i, Math.min(messages.size(), i + 500));
                BulkResponse r = internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(chunk), BulkResponse.class);
                if (r != null && r.ids() != null) ids.addAll(r.ids());
                else for (int j = 0; j < chunk.size(); j++) ids.add(null);
            }
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
            while (ids.size() < messages.size()) ids.add(null);
        }
        return ids;
    }

    public Map<UUID, DeliveryStatus> delivery(Collection<UUID> emailIds) {
        Map<UUID, DeliveryStatus> out = new HashMap<>();
        List<UUID> ids = emailIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return out;
        try {
            StatusResponse r = internal.post(Service.NOTIFICATION, "/internal/messages/status", new StatusRequest(ids), StatusResponse.class);
            if (r != null && r.items() != null) for (DeliveryStatus s : r.items()) out.put(s.id(), s);
        } catch (RuntimeException e) {
            log.warn("Delivery status not read: {}", e.getMessage());
        }
        return out;
    }
}
