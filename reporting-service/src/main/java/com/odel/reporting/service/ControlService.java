package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.config.ReportingProperties;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.repository.StoreRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Freshness ("updated 6:00 am"), the ODeL admin's refresh now (at most every 5 minutes, in the background) and the university's settings. */
@Service
public class ControlService {
    private static final Logger log = LoggerFactory.getLogger(ControlService.class);
    private final StoreRepository store;
    private final RefreshService refresh;
    private final AccessService access;
    private final AuditService audit;
    private final ReportingProperties props;
    private final Clock clock;
    private final ExecutorService background = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "reporting-refresh");
        t.setDaemon(true);
        return t;
    });

    public ControlService(StoreRepository store, RefreshService refresh, AccessService access, AuditService audit, ReportingProperties props, Clock clock) {
        this.store = store;
        this.refresh = refresh;
        this.access = access;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    public Status status(CurrentUser cu) {
        access.scope(cu);
        Instant now = clock.instant();
        Instant computedAt = store.university().map(StoreRepository.Stored::computedAt).orElse(null);
        RunView last = store.lastRun().map(r -> new RunView(r.trigger(), r.startedAt(), r.finishedAt(), r.durationMs(), r.status(), r.message())).orElse(null);
        Instant available = availableAt();
        boolean canRefresh = (cu.activeRole() == com.odel.common.security.Role.ODEL_ADMIN || cu.activeRole() == com.odel.common.security.Role.ODEL_DIRECTOR) && (available == null || !available.isAfter(now));
        Instant next = last == null || last.startedAt() == null ? null : last.startedAt().plus(props.refreshEvery());
        return new Status(computedAt, Labels.when(computedAt, now), refresh.isRunning(TenantContext.require()) || store.running(now), last, next, "02:00",
                canRefresh, available != null && available.isAfter(now) ? available : null);
    }

    /** When each university last asked for a refresh (before its run row exists: the run starts in the background). */
    private final java.util.concurrent.ConcurrentHashMap<UUID, Instant> asked = new java.util.concurrent.ConcurrentHashMap<>();

    Instant availableAt() {
        Instant db = store.lastManual().map(r -> r.startedAt()).orElse(null);
        Instant mem = asked.get(TenantContext.require());
        Instant last = db == null ? mem : mem == null || db.isAfter(mem) ? db : mem;
        return last == null ? null : last.plus(props.manualRefreshGap());
    }

    public Started refreshNow(CurrentUser cu) {
        access.requireRefresh(cu);
        Instant now = clock.instant();
        UUID tenant = TenantContext.require();
        if (refresh.isRunning(tenant) || store.running(now)) {
            throw new ApiException(HttpStatus.CONFLICT, "running", "A refresh is running. The numbers update in a minute.");
        }
        Instant available = availableAt();
        if (available != null && available.isAfter(now)) {
            Instant last = available.minus(props.manualRefreshGap());
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_soon", "The numbers were refreshed at " + Labels.when(last, now).replace("Today · ", "")
                    + ". You can refresh again from " + Labels.when(available, now).replace("Today · ", "") + ".");
        }
        if (asked.put(tenant, now) instanceof Instant before && before.plus(props.manualRefreshGap()).isAfter(now)) {
            asked.put(tenant, before);
            throw new ApiException(HttpStatus.CONFLICT, "running", "A refresh is running. The numbers update in a minute.");
        }
        AuditService.Actor actor = access.actor(cu);
        audit.record(new AuditService.Entry(tenant, actor, "REPORTING_REFRESHED", "reporting", null, actor.name() + " refreshed the dashboards", null, null));
        background.submit(() -> TenantContext.runAs(tenant, () -> {
            try {
                refresh.refresh("MANUAL", false, actor.name(), null);
            } catch (RuntimeException e) {
                log.warn("Manual refresh failed for {}: {}", tenant, e.getMessage());
            }
        }));
        return new Started("STARTED");
    }

    public SettingsView settings(CurrentUser cu) {
        access.scope(cu);
        StoreRepository.SettingsRow s = store.settings();
        return new SettingsView(s.inactiveDays(), s.weeklyActiveTarget());
    }

    public SettingsView saveSettings(CurrentUser cu, SettingsView in) {
        access.requireAdminWrite(cu);
        StoreRepository.SettingsRow before = store.settings();
        int days = in == null || in.inactiveDays() == null ? before.inactiveDays() : in.inactiveDays();
        int target = in == null || in.weeklyActiveTarget() == null ? before.weeklyActiveTarget() : in.weeklyActiveTarget();
        if (days < 7 || days > 60) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose between 7 and 60 days.", Map.of("inactiveDays", "Choose between 7 and 60 days."));
        }
        if (target < 10 || target > 100) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a target between 10% and 100%.", Map.of("weeklyActiveTarget", "Choose a target between 10% and 100%."));
        }
        AuditService.Actor actor = access.actor(cu);
        StoreRepository.SettingsRow after = new StoreRepository.SettingsRow(days, target);
        store.saveSettings(after, actor.name(), clock.instant());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "REPORTING_SETTINGS_CHANGED", "reporting", null,
                actor.name() + " set inactivity to " + days + " days and the weekly-active target to " + target + "%",
                Map.of("inactiveDays", before.inactiveDays(), "weeklyActiveTarget", before.weeklyActiveTarget()),
                Map.of("inactiveDays", days, "weeklyActiveTarget", target)));
        if (days != before.inactiveDays() || target != before.weeklyActiveTarget()) {
            UUID tenant = TenantContext.require();
            background.submit(() -> TenantContext.runAs(tenant, () -> {
                try {
                    refresh.refresh("SETTINGS", true, actor.name(), null);   // inactivity worked out again at once with the new days
                } catch (RuntimeException e) {
                    log.info("Refresh after the settings change not run for {}: {}", tenant, e.getMessage());
                }
            }));
        }
        return new SettingsView(days, target);
    }
}
