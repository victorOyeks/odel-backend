package com.odel.common.features;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The provider's feature switches per university (tenant-service, B10), read through one small internal call and kept for 30 seconds.
 * A feature with no switch saved is on. When tenant-service cannot answer, the feature counts as on (a restart never stops an exam).
 */
@Component
public class FeatureSwitches {
    public static final String PROCTORED_EXAMS = "PROCTORED_EXAMS";
    public static final String ASSESSMENTS = "ASSESSMENTS";
    public static final String FORUMS = "FORUMS";
    public static final String TRANSCRIPTS = "TRANSCRIPTS";

    private static final Logger log = LoggerFactory.getLogger(FeatureSwitches.class);
    private static final long KEEP_MILLIS = 30_000;
    private static final int MAX_UNIVERSITIES = 1000;

    private final InternalClient internal;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    record Cached(Map<String, Boolean> switches, long loadedAt) {}

    /** What tenant-service answers: {"features":{"PROCTORED_EXAMS":true,…}}. */
    public record Switches(Map<String, Boolean> features) {}

    public FeatureSwitches(InternalClient internal) {
        this.internal = internal;
    }

    /** Is this feature on for the current university? */
    public boolean isOn(String feature) {
        Map<String, Boolean> switches = switchesForCurrentUniversity();
        Boolean enabled = switches.get(feature);
        if (enabled == null) {
            return true;
        }
        return enabled;
    }

    /** Refuses with 403 feature_off when the provider switched the feature off for this university. what: "Online proctored exams". */
    public void require(String feature, String what) {
        if (isOn(feature)) {
            return;
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "feature_off",
                what + " are switched off for your university. Ask the ODeL office if you need them.");
    }

    private Map<String, Boolean> switchesForCurrentUniversity() {
        UUID tenantId = TenantContext.current();
        if (TenantContext.NONE.equals(tenantId) || TenantContext.PLATFORM_TENANT_ID.equals(tenantId)) {
            return Map.of();
        }
        Cached cached = cache.get(tenantId);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.loadedAt() < KEEP_MILLIS) {
            return cached.switches();
        }
        Map<String, Boolean> loaded = load(tenantId);
        if (loaded == null) {
            return Map.of();
        }
        if (cache.size() > MAX_UNIVERSITIES) {
            cache.clear();
        }
        cache.put(tenantId, new Cached(loaded, now));
        return loaded;
    }

    private Map<String, Boolean> load(UUID tenantId) {
        try {
            Switches answer = internal.get(InternalClient.Service.TENANT, "/internal/tenants/" + tenantId + "/features", Switches.class);
            if (answer == null || answer.features() == null) {
                return new HashMap<>();
            }
            return answer.features();
        } catch (RuntimeException e) {
            log.warn("Feature switches not read for {}: {}", tenantId, e.getMessage());
            return null;
        }
    }

    /** For tests and after a change in this same service. */
    public void forget(UUID tenantId) {
        cache.remove(tenantId);
    }
}
