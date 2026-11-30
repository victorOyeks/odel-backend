package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.PeerDtos.*;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.repository.StoreRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * One refresh of a university's store: read everything (the semester, students, registrations, fees, sign-ins, content, live classes,
 * tutorial check-ins, structure, staffing, results), work it out ({@link Aggregator}) and replace the store. Runs one at a time per
 * university; each run is logged in refresh_runs.
 */
@Service
public class RefreshService {
    private static final Logger log = LoggerFactory.getLogger(RefreshService.class);
    private final PeerClient peers;
    private final StoreRepository store;
    private final Clock clock;
    private final Set<UUID> running = Collections.synchronizedSet(new HashSet<>());

    public RefreshService(PeerClient peers, StoreRepository store, Clock clock) {
        this.peers = peers;
        this.store = store;
        this.clock = clock;
    }

    public record Done(Instant computedAt, long durationMs, int students) {}

    public boolean isRunning(UUID tenant) {
        return running.contains(tenant);
    }

    /** Refreshes the university in context. trigger: SCHEDULE | NIGHTLY | MANUAL | DEV; at: the time to work it out for (null: now). */
    public Done refresh(String trigger, boolean nightly, String byName, Instant at) {
        UUID tenant = TenantContext.require();
        if (!running.add(tenant)) throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "running", "A refresh is running. The numbers update in a minute.");
        long t0 = System.currentTimeMillis();
        Instant now = at != null ? at : clock.instant();
        UUID run = store.startRun(trigger, byName, clock.instant());
        try {
            Sources s = read(now, nightly);
            Snapshot snap = Aggregator.compute(s);
            Instant nightlyAt = nightly ? now : store.university().map(StoreRepository.Stored::nightlyAt).orElse(null);
            store.replace(snap, now, nightlyAt);
            long ms = System.currentTimeMillis() - t0;
            store.finishRun(run, "DONE", clock.instant(), ms, snap.students().size(), null);
            store.trimRuns();
            return new Done(now, ms, snap.students().size());
        } catch (RuntimeException e) {
            store.finishRun(run, "FAILED", clock.instant(), System.currentTimeMillis() - t0, null, e.getMessage());
            throw e;
        } finally {
            running.remove(tenant);
        }
    }

    Sources read(Instant now, boolean nightly) {
        StoreRepository.SettingsRow settings = store.settings();
        Semesters sems = peers.semesters();
        SemesterItem current = current(sems);
        List<SemesterItem> all = sems == null || sems.items() == null ? List.of() : sems.items();
        if (current == null) {
            return new Sources(now, settings.inactiveDays(), settings.weeklyActiveTarget(), null, all, peers.roster().items(), List.of(), Set.of(),
                    Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    Map.of(), Map.of(), Map.of(), List.of(), null, store.inactiveFlags(), nightly);
        }
        UUID sem = current.id();
        Reference ref = peers.reference();
        Grading grading = peers.grading(current.sessionId());
        Teaching teaching = peers.teaching(current.sessionId());
        Coordinators coords = peers.coordinators(current.sessionId());
        List<StaffMember> staff = peers.staff();
        Map<UUID, String> names = new HashMap<>();
        Map<UUID, UUID> hod = new HashMap<>();
        for (StaffMember m : staff) {
            if (m.id() == null) continue;
            names.put(m.id(), m.fullName());
            if ("SUSPENDED".equals(m.status()) || m.roles() == null) continue;
            for (StaffRole r : m.roles()) if ("HOD".equals(r.role()) && r.scopeId() != null) hod.putIfAbsent(r.scopeId(), m.id());
        }
        Map<UUID, UUID> coordinators = new HashMap<>();
        for (CentreCoordinator c : coords == null || coords.items() == null ? List.<CentreCoordinator>of() : coords.items()) {
            if (c.centreId() != null && c.userId() != null) coordinators.put(c.centreId(), c.userId());
        }
        Map<UUID, Instant> signIns = new HashMap<>();
        SignIns sis = peers.signIns();
        for (SignIn si : sis.items() == null ? List.<SignIn>of() : sis.items()) {
            if (si.studentId() != null && si.lastSignInAt() != null) signIns.merge(si.studentId(), si.lastSignInAt(), (a, b) -> a.isAfter(b) ? a : b);
        }
        PaymentSummary pay = peers.payments(sem);
        Instant since = current.startsOn() == null ? now.minusSeconds(180L * 86400) : current.startsOn().atStartOfDay(Aggregator.LAGOS).toInstant();
        return new Sources(now, settings.inactiveDays(), settings.weeklyActiveTarget(), current, all, peers.roster().items(),
                peers.registrations(sem).items(), pay.paidStudentIds() == null ? Set.of() : new HashSet<>(pay.paidStudentIds()), signIns,
                peers.content(sem).items(), peers.readiness(sem).items(), peers.classes(sem).items(), peers.liveAttendance(sem).items(),
                peers.checkIns(since).items(), ref.programmes(), ref.centres(), grading.departments(), grading.faculties(), grading.courses(),
                teaching == null ? List.of() : teaching.items(), coordinators, names, hod, peers.cbtCentres().items(), peers.results(),
                store.inactiveFlags(), nightly);
    }

    static SemesterItem current(Semesters s) {
        if (s == null || s.items() == null) return null;
        return s.items().stream().filter(i -> i.id().equals(s.currentSemesterId())).findFirst().orElse(null);
    }

    /** For the jobs: every university that tenant-service lists (active ones) plus those that already have a store. */
    public List<UUID> universities() {
        Set<UUID> out = new LinkedHashSet<>();
        try {
            for (TenantView t : peers.universities()) {
                if (t.id() != null && !"SUSPENDED".equals(t.status()) && !"DELETED".equals(t.status())) out.add(t.id());
            }
        } catch (RuntimeException e) {
            log.warn("Universities not listed ({}); refreshing the stored ones", e.getMessage());
        }
        out.addAll(store.storedUniversities());
        return new ArrayList<>(out);
    }
}
