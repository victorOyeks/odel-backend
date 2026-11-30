package com.odel.assessment.service;

import com.odel.assessment.config.AssessmentProperties;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Background work, per university and in batches: every 30 seconds quiz attempts whose time ran out are submitted; every 15 seconds
 * waiting uploads get their originality check.
 */
@Service
public class AssessmentJobs {
    private static final Logger log = LoggerFactory.getLogger(AssessmentJobs.class);
    private final JdbcTemplate jdbc;
    private final AttemptService attempts;
    private final OriginalityService originality;
    private final AssessmentProperties props;
    private final Clock clock;

    public AssessmentJobs(JdbcTemplate jdbc, AttemptService attempts, OriginalityService originality, AssessmentProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.attempts = attempts;
        this.originality = originality;
        this.props = props;
        this.clock = clock;
    }

    public record Ran(int autoSubmitted, int checked) {}

    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    public void timerTick() {
        if (!props.jobsEnabled()) {
            return;
        }
        try {
            submitExpired(clock.instant());
        } catch (Exception e) {
            log.warn("Quiz timer job failed: {}", e.getMessage(), e);
        }
    }

    @Scheduled(fixedDelayString = "PT15S", initialDelayString = "PT20S")
    public void originalityTick() {
        if (!props.jobsEnabled()) {
            return;
        }
        try {
            checkOriginality();
        } catch (Exception e) {
            log.warn("Originality job failed: {}", e.getMessage(), e);
        }
    }

    /** Both jobs now (the dev endpoint). */
    public Ran runNow() {
        int submitted = submitExpired(clock.instant());
        int checked = checkOriginality();
        return new Ran(submitted, checked);
    }

    /** Submits attempts past their end, university by university. */
    int submitExpired(Instant now) {
        Timestamp before = Timestamp.from(now.minus(QuizTimer.GRACE));
        List<UUID> tenants = jdbc.queryForList("select distinct tenant_id from attempts where status = 'IN_PROGRESS' and ends_at < ?", UUID.class, before);
        int submitted = 0;
        for (UUID tenant : tenants) {
            try {
                Integer count = TenantContext.runAs(tenant, () -> attempts.submitExpired(now));
                submitted += count == null ? 0 : count;
            } catch (RuntimeException e) {
                log.warn("Quiz timer failed for {}: {}", tenant, e.getMessage());
            }
        }
        return submitted;
    }

    /** Checks waiting uploads, university by university (20 at a time each). */
    int checkOriginality() {
        List<UUID> tenants = jdbc.queryForList("select distinct tenant_id from submissions where originality_status = 'PENDING'", UUID.class);
        int checked = 0;
        for (UUID tenant : tenants) {
            try {
                Integer count = TenantContext.runAs(tenant, originality::checkWaiting);
                checked += count == null ? 0 : count;
            } catch (RuntimeException e) {
                log.warn("Originality check failed for {}: {}", tenant, e.getMessage());
            }
        }
        return checked;
    }
}
