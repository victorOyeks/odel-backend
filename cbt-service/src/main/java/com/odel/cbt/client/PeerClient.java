package com.odel.cbt.client;

import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.PeerDtos.*;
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
 * cbt-service → the other services: semesters, centres with rooms and coordinators (academic), class lists (registration), students
 * (student), fee status (payment), invigilators and names (identity), the university (tenant) and messages (notification). Short caches
 * per university. Nothing here is called on the exam hall's answer path.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private final InternalClient internal;
    private final CbtProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, CbtProperties props) {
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

    public void forget() {
        cache.clear();
    }

    // ---- academic
    public Semesters semesters() {
        return cached("semesters", 30_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class));
    }

    public List<CbtCentre> centres() {
        CbtCentres c = cached("centres", 10_000, () -> internal.get(Service.ACADEMIC, "/internal/academic/cbt/centres", CbtCentres.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    /** Two seconds only: a replaced centre coordinator loses the centre at once. */
    public Coordinators coordinators(UUID sessionId) {
        return cached("coordinators" + sessionId, 2_000, () -> internal.get(Service.ACADEMIC,
                "/internal/academic/coordinators" + (sessionId == null ? "" : "?sessionId=" + sessionId), Coordinators.class));
    }

    // ---- registration
    public List<CourseStudent> classList(UUID courseId, UUID semesterId) {
        CourseStudents c = cached("class" + courseId + semesterId, 5_000, () -> internal.getAt(props.registrationUrl(),
                "/internal/registration/courses/" + courseId + "/students?semesterId=" + semesterId, CourseStudents.class));
        return c == null || c.items() == null ? List.of() : c.items();
    }

    public void forgetClassList(UUID courseId, UUID semesterId) {
        cache.remove(TenantContext.current() + "|class" + courseId + semesterId);
    }

    // ---- student
    public StudentRef studentByUser(UUID userId) {
        return cached("student" + userId, 60_000, () -> internal.get(Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class));
    }

    public Map<UUID, StudentRef> roster() {
        Roster r = cached("roster", 30_000, () -> internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class));
        Map<UUID, StudentRef> out = new HashMap<>();
        if (r != null && r.items() != null) for (StudentRef s : r.items()) out.put(s.id(), s);
        return out;
    }

    // ---- payment
    public Map<UUID, FeeStatus> fees(UUID semesterId, Collection<UUID> studentIds) {
        Map<UUID, FeeStatus> out = new HashMap<>();
        List<UUID> ids = new ArrayList<>(new LinkedHashSet<>(studentIds));
        for (int i = 0; i < ids.size(); i += 500) {
            FeeStatuses r = internal.post(Service.PAYMENTS, "/internal/payments/fee-status/bulk",
                    new FeeBulkIn(semesterId, ids.subList(i, Math.min(ids.size(), i + 500))), FeeStatuses.class);
            if (r != null && r.items() != null) for (FeeStatus f : r.items()) if (f.studentId() != null) out.put(f.studentId(), f);
        }
        return out;
    }

    // ---- identity
    public List<Staff> staff(String role) {
        return cached("staff" + role, 5_000, () -> {
            List<Staff> s = internal.get(Service.IDENTITY, "/internal/staff?role=" + role, new ParameterizedTypeReference<List<Staff>>() {});
            return s == null ? List.<Staff>of() : s;
        });
    }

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
        try {
            TenantView t = tenant();
            return new TenantLook(t.name(), t.shortName(), t.primaryColor() == null ? "#1A2368" : t.primaryColor());
        } catch (RuntimeException e) {
            return new TenantLook("Your university", "ODeL", "#1A2368");
        }
    }

    public String portal() {
        try {
            String p = tenant().portalUrl();
            return p == null ? "" : p.replaceAll("/+$", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ---- notification (a failed hand-over is logged, never fatal)
    public boolean sendAll(List<Message> messages) {
        if (messages.isEmpty()) return true;
        try {
            for (int i = 0; i < messages.size(); i += 200) {
                internal.post(Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(messages.subList(i, Math.min(messages.size(), i + 200))), Map.class);
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
            return false;
        }
    }
}
