package com.odel.reporting.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.config.ReportingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Every 15 minutes: refresh every university's store. Each night (02:00 Africa/Lagos): the same, deciding inactivity. One failure never stops the others. */
@Service
public class ReportingJobs {
    private static final Logger log = LoggerFactory.getLogger(ReportingJobs.class);
    private final RefreshService refresh;
    private final ReportingProperties props;

    public ReportingJobs(RefreshService refresh, ReportingProperties props) {
        this.refresh = refresh;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${odel.reporting.refresh-every:PT15M}", initialDelayString = "PT1M")
    public void every15Minutes() {
        if (props.jobsEnabled()) runAll("SCHEDULE", false);
    }

    @Scheduled(cron = "${odel.reporting.nightly-cron:0 0 2 * * *}", zone = "Africa/Lagos")
    public void nightly() {
        if (props.jobsEnabled()) runAll("NIGHTLY", true);
    }

    public int runAll(String trigger, boolean nightly) {
        int done = 0;
        for (UUID t : refresh.universities()) {
            try {
                TenantContext.runAs(t, () -> refresh.refresh(trigger, nightly, null, null));
                done++;
            } catch (RuntimeException e) {
                log.warn("Reporting refresh failed for {}: {}", t, e.getMessage());
            }
        }
        return done;
    }
}
