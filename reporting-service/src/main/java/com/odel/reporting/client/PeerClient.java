package com.odel.reporting.client;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import com.odel.common.internal.InternalClient.Service;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.config.ReportingProperties;
import com.odel.reporting.dto.PeerDtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * reporting-service → the other services, read only. A source that is down (503) or not deployed yet (404: centre-service before B7
 * ships) gives "nothing" for that part, logged; the refresh carries on with the rest. The coordinator scope (who coordinates which
 * centre) is read per request with a short cache, never from the store.
 */
@Component
public class PeerClient {
    private static final Logger log = LoggerFactory.getLogger(PeerClient.class);
    private final InternalClient internal;
    private final ReportingProperties props;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Object value, long at) {}

    public PeerClient(InternalClient internal, ReportingProperties props) {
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
        if (cache.size() > 2000) cache.clear();
        return v;
    }

    /**
     * B10 hook for assessment completion: assessment-service (B8) answers GET /internal/assessments/completion?semesterId= with
     * {"items":[{"studentId","set":4,"done":3}]}. Until it does (not running, not built yet, or any failure), empty: the report shows "–".
     */
    public java.util.Optional<AssessmentCompletion> assessmentCompletion(UUID semesterId) {
        try {
            AssessmentCompletion answer = internal.getAt(props.assessmentUrl(), "/internal/assessments/completion?semesterId=" + semesterId,
                    AssessmentCompletion.class);
            if (answer == null || answer.items() == null) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(answer);
        } catch (RuntimeException e) {
            log.info("Assessment completion not available: {}", e.getMessage());
            return java.util.Optional.empty();
        }
    }

    /** A part of the refresh that may be missing: 404 or 503 → the fallback. Any other failure stops the refresh. */
    private <T> T optional(String what, Supplier<T> call, T fallback) {
        try {
            T v = call.get();
            return v == null ? fallback : v;
        } catch (ApiException e) {
            int s = e.status().value();
            if (s == 404 || s == 503) {
                log.info("{} not available ({}): counted as none this run", what, s);
                return fallback;
            }
            throw e;
        }
    }

    // ---- tenant
    public List<TenantView> universities() {
        List<TenantView> l = internal.get(Service.TENANT, "/internal/tenants", new ParameterizedTypeReference<List<TenantView>>() {});
        return l == null ? List.of() : l;
    }

    /** The university's name for report headers (cached a minute; blank when tenant-service is unreachable). */
    public String universityName() {
        try {
            TenantView t = cached("tenant", 60_000, () -> internal.get(Service.TENANT, "/internal/tenants/" + TenantContext.require(), TenantView.class));
            return t == null ? "" : t.name();
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ---- academic
    public Semesters semesters() {
        return internal.get(Service.ACADEMIC, "/internal/academic/semesters", Semesters.class);
    }

    public Semesters semestersCached() {
        return cached("semesters", 30_000, this::semesters);
    }

    public Reference reference() {
        return internal.get(Service.ACADEMIC, "/internal/academic/reference", Reference.class);
    }

    public Grading grading(UUID sessionId) {
        return optional("grading", () -> internal.get(Service.ACADEMIC, "/internal/academic/grading?sessionId=" + sessionId, Grading.class),
                new Grading(null, List.of(), List.of(), List.of()));
    }

    public Teaching teaching(UUID sessionId) {
        return internal.get(Service.ACADEMIC, "/internal/academic/teaching?sessionId=" + sessionId, Teaching.class);
    }

    public Coordinators coordinators(UUID sessionId) {
        return internal.get(Service.ACADEMIC, "/internal/academic/coordinators" + (sessionId == null ? "" : "?sessionId=" + sessionId), Coordinators.class);
    }

    /** The coordinator scope, read fresh (10 s cache): staffing is the one source of truth for who coordinates which centre. */
    public Coordinators coordinatorsNow() {
        return cached("coordinators", 10_000, () -> coordinators(null));
    }

    public CbtCentres cbtCentres() {
        return optional("CBT rooms", () -> internal.get(Service.ACADEMIC, "/internal/academic/cbt/centres", CbtCentres.class), new CbtCentres(List.of()));
    }

    // ---- student
    public Roster roster() {
        return internal.get(Service.STUDENTS, "/internal/students/roster", Roster.class);
    }

    // ---- registration
    public Registrations registrations(UUID semesterId) {
        return optional("registrations", () -> internal.getAt(props.registrationUrl(), "/internal/registration/registrations?semesterId=" + semesterId,
                Registrations.class), new Registrations(semesterId, List.of()));
    }

    // ---- payment
    public PaymentSummary payments(UUID semesterId) {
        return optional("fees", () -> internal.get(Service.PAYMENTS, "/internal/payments/summary?semesterId=" + semesterId, PaymentSummary.class),
                new PaymentSummary(semesterId, 0, List.of()));
    }

    // ---- identity
    public SignIns signIns() {
        return optional("sign-ins", () -> internal.get(Service.IDENTITY, "/internal/students/sign-ins", SignIns.class), new SignIns(List.of()));
    }

    public List<StaffMember> staff() {
        List<StaffMember> l = internal.get(Service.IDENTITY, "/internal/staff", new ParameterizedTypeReference<List<StaffMember>>() {});
        return l == null ? List.of() : l;
    }

    public String name(UUID userId) {
        try {
            UserRef u = cached("user" + userId, 300_000, () -> internal.get(Service.IDENTITY, "/internal/users/" + userId, UserRef.class));
            return u == null ? null : u.fullName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- content
    public ContentActivities content(UUID semesterId) {
        return optional("content activity", () -> internal.getAt(props.contentUrl(), "/internal/content/activity?semesterId=" + semesterId,
                ContentActivities.class), new ContentActivities(List.of()));
    }

    public Readiness readiness(UUID semesterId) {
        return optional("content readiness", () -> internal.getAt(props.contentUrl(), "/internal/content/readiness?semesterId=" + semesterId,
                Readiness.class), new Readiness(List.of()));
    }

    // ---- live
    public LiveClasses classes(UUID semesterId) {
        return optional("live classes", () -> internal.getAt(props.liveUrl(), "/internal/live/classes?semesterId=" + semesterId, LiveClasses.class),
                new LiveClasses(List.of()));
    }

    public LiveAttendances liveAttendance(UUID semesterId) {
        return optional("live attendance", () -> internal.getAt(props.liveUrl(), "/internal/live/attendance?semesterId=" + semesterId,
                LiveAttendances.class), new LiveAttendances(List.of()));
    }

    // ---- results
    public ResultsOverview results() {
        return optional("results", () -> internal.getAt(props.resultsUrl(), "/internal/results/overview", ResultsOverview.class),
                new ResultsOverview(null, null, null, List.of(), List.of()));
    }

    // ---- centre-service (B7 interface): tutorial check-ins since the semester's start
    public CheckIns checkIns(Instant since) {
        return optional("tutorial check-ins", () -> internal.getAt(props.centreUrl(), "/internal/centre/attendance?since=" + since, CheckIns.class),
                new CheckIns(List.of()));
    }
}
