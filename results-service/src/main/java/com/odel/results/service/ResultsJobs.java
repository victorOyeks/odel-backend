package com.odel.results.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.results.config.ResultsProperties;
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

/** Every minute: scheduled publications that are due, then portal records still pending. Per university. */
@Service
public class ResultsJobs {
    private static final Logger log = LoggerFactory.getLogger(ResultsJobs.class);
    private final JdbcTemplate jdbc;
    private final PublishService publish;
    private final SyncService sync;
    private final ResultsProperties props;
    private final Clock clock;

    public ResultsJobs(JdbcTemplate jdbc, PublishService publish, SyncService sync, ResultsProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.publish = publish;
        this.sync = sync;
        this.props = props;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void tick() {
        if (!props.jobsEnabled()) return;
        try {
            run(clock.instant());
        } catch (Exception e) {
            log.warn("Results jobs failed: {}", e.getMessage(), e);
        }
    }

    public record Ran(int published, int retried) {}

    /** now: the time to compare scheduled publications with (the dev endpoint may pass a later one). */
    public Ran run(Instant now) {
        int published = 0, retried = 0;
        List<UUID> due = jdbc.queryForList("select distinct tenant_id from publications where status = 'SCHEDULED' and scheduled_for <= ?", UUID.class, Timestamp.from(now));
        for (UUID t : due) {
            try {
                Integer n = TenantContext.runAs(t, () -> publish.runDue(now));
                published += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("Scheduled publishing failed for {}: {}", t, e.getMessage());
            }
        }
        List<UUID> pending = jdbc.queryForList("select distinct tenant_id from sync_records where status = 'PENDING'", UUID.class);
        for (UUID t : pending) {
            try {
                Integer n = TenantContext.runAs(t, sync::retryPending);
                retried += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("Portal retry failed for {}: {}", t, e.getMessage());
            }
        }
        return new Ran(published, retried);
    }
}
