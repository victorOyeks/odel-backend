package com.odel.centre.client;

import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.common.internal.InternalClient;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * reporting-service owns activity (docs/api-b7-centres.md section 12): last activity, inactive after 14 days (computed nightly there),
 * attendance %. Kept 60 seconds per centre. When reporting-service cannot be reached the answer is "not available", never an error:
 * the coordinator's lists still load.
 */
@Component
public class ReportingClient {
    private static final Logger log = LoggerFactory.getLogger(ReportingClient.class);
    private static final long KEEP_MS = 60_000;
    private final InternalClient internal;
    private final CentreProperties props;
    private final ConcurrentHashMap<String, Object[]> cache = new ConcurrentHashMap<>();

    public ReportingClient(InternalClient internal, CentreProperties props) {
        this.internal = internal;
        this.props = props;
    }

    /** Every student of the centre; empty when reporting-service is not reachable. */
    public Optional<Activity> activity(UUID centreId) {
        String k = TenantContext.current() + "|a|" + centreId;
        Object[] c = cache.get(k);
        if (c != null && System.currentTimeMillis() - (long) c[0] < KEEP_MS) return Optional.ofNullable((Activity) c[1]);
        Activity a = null;
        try {
            a = internal.getAt(props.reportingUrl(), "/internal/reporting/activity/students?centreId=" + centreId, Activity.class);
        } catch (RuntimeException e) {
            log.warn("Activity not read from reporting-service: {}", e.getMessage());
        }
        cache.put(k, new Object[]{System.currentTimeMillis(), a});
        if (cache.size() > 2000) cache.clear();
        return Optional.ofNullable(a);
    }

    public Optional<ActivitySummary> summary(UUID centreId) {
        String k = TenantContext.current() + "|s|" + centreId;
        Object[] c = cache.get(k);
        if (c != null && System.currentTimeMillis() - (long) c[0] < KEEP_MS) return Optional.ofNullable((ActivitySummary) c[1]);
        ActivitySummary s = null;
        try {
            s = internal.getAt(props.reportingUrl(), "/internal/reporting/activity/centres/" + centreId + "/summary", ActivitySummary.class);
        } catch (RuntimeException e) {
            log.warn("Activity summary not read from reporting-service: {}", e.getMessage());
        }
        cache.put(k, new Object[]{System.currentTimeMillis(), s});
        return Optional.ofNullable(s);
    }

    public void forget() {
        cache.clear();
    }
}
