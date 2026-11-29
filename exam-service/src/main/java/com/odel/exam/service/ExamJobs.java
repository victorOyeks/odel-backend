package com.odel.exam.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.exam.config.ExamProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/** Every five minutes: tells each lecturer once that the theory scripts are ready (no new submission for the quiet time). Per university. */
@Service
public class ExamJobs {
    private static final Logger log = LoggerFactory.getLogger(ExamJobs.class);
    private final JdbcTemplate jdbc;
    private final MarkingService marking;
    private final ExamProperties props;
    private final TransactionTemplate tx;

    public ExamJobs(JdbcTemplate jdbc, MarkingService marking, ExamProperties props, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.marking = marking;
        this.props = props;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void tick() {
        if (!props.jobsEnabled()) return;
        try {
            run(props.scriptsReadyAfterMinutes());
        } catch (Exception e) {
            log.warn("Exam jobs failed: {}", e.getMessage(), e);
        }
    }

    public int run(int afterMinutes) {
        List<UUID> tenants = jdbc.queryForList("""
                select distinct tenant_id from exams where mode = 'CBT' and status = 'MARKING' and scripts_told_at is null
                and last_submission_at is not null and theory_ids <> '[]'""", UUID.class);
        int sent = 0;
        for (UUID t : tenants) {
            try {
                Integer n = TenantContext.runAs(t, () -> tx.execute(s -> marking.scriptsReadyJob(afterMinutes)));
                sent += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("Scripts-ready job failed for {}: {}", t, e.getMessage());
            }
        }
        return sent;
    }
}
