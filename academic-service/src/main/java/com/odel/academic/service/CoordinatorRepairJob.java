package com.odel.academic.service;

import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One-off repair after each start (29 Nov 2026: Centre coordinator roles had drifted from the staffing): for every university,
 * a role on a free centre becomes the coordinator there, and every coordinator's roles are made to list exactly the centres
 * they coordinate. Retries every two minutes until identity-service answers for every university, then stops. Idempotent.
 */
@Component
public class CoordinatorRepairJob {
    private static final Logger log = LoggerFactory.getLogger(CoordinatorRepairJob.class);
    private final JdbcTemplate jdbc;
    private final CoordinatorService coordinators;
    private final Set<UUID> done = new HashSet<>();

    public CoordinatorRepairJob(JdbcTemplate jdbc, CoordinatorService coordinators) {
        this.jdbc = jdbc;
        this.coordinators = coordinators;
    }

    @Scheduled(initialDelayString = "PT40S", fixedDelayString = "PT2M")
    public synchronized void run() {
        List<UUID> tenants;
        try {
            tenants = jdbc.queryForList("select distinct tenant_id from centres", UUID.class);
        } catch (RuntimeException e) {
            log.warn("Coordinator repair: could not list universities: {}", e.getMessage());
            return;
        }
        for (UUID t : tenants) {
            if (done.contains(t)) continue;
            try {
                Integer n = TenantContext.runAs(t, () -> coordinators.reconcile(true, new AuditService.Actor(null, t, "System", null)));
                done.add(t);
                if (n != null && n > 0) log.info("Coordinator repair: {} people's Centre coordinator roles checked for {}", n, t);
            } catch (RuntimeException e) {
                log.warn("Coordinator repair for {} will be retried: {}", t, e.getMessage());
            }
        }
    }
}
