package com.odel.tenant.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.tenant.dto.OperationsDtos.FeatureIn;
import com.odel.tenant.dto.OperationsDtos.FeatureView;
import com.odel.tenant.dto.OperationsDtos.Features;
import com.odel.tenant.entity.Tenant;
import com.odel.tenant.repository.TenantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SA-07 feature switches per university. Every feature is on until the provider switches it off with a reason; services read the
 * switches through GET /internal/tenants/{id}/features (common FeatureSwitches keeps them 30 seconds).
 */
@Service
public class FeatureSwitchService {
    /** A feature the provider can switch, with its label and whether it exists yet. */
    public record Feature(String key, String label, String description, boolean available) {}

    public static final List<Feature> FEATURES = List.of(
            new Feature("PROCTORED_EXAMS", "Online proctored exams", "Exams sat from home with the camera on", true),
            new Feature("ASSESSMENTS", "Quizzes and assignments", "Coursework set and marked online", true),
            new Feature("FORUMS", "Course forums", "Discussion boards for each course", true),
            new Feature("TRANSCRIPTS", "Transcript requests", "Students ask the Registry for transcripts online", true),
            new Feature("OWN_CLASSROOM", "Own live classroom", "Live classes without Google Meet (V2)", false));

    record Saved(boolean enabled, String reason, String changedByName, Instant changedAt) {}

    private final TenantRepository tenants;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public FeatureSwitchService(TenantRepository tenants, JdbcTemplate jdbc, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.tenants = tenants;
        this.jdbc = jdbc;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** SA-07: every feature for one university, on or off, with who changed it last. */
    public Features list(UUID tenantId) {
        Tenant tenant = university(tenantId);
        Map<String, Saved> saved = saved(tenantId);
        List<FeatureView> items = new ArrayList<>();
        for (Feature feature : FEATURES) {
            items.add(view(feature, saved.get(feature.key())));
        }
        return new Features(tenant.getId(), tenant.getName(), items);
    }

    /** What services read: the switch of every feature (off only where the provider switched it off). */
    public Map<String, Boolean> switches(UUID tenantId) {
        Map<String, Saved> saved = saved(tenantId);
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (Feature feature : FEATURES) {
            Saved row = saved.get(feature.key());
            boolean enabled = feature.available() && (row == null || row.enabled());
            out.put(feature.key(), enabled);
        }
        return out;
    }

    /** SA-07b: switch a feature on or off for a university, with a reason (audited). */
    public FeatureView change(UUID tenantId, String key, FeatureIn in, AuditService.Actor actor) {
        Tenant tenant = university(tenantId);
        Feature feature = feature(key);
        if (!feature.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_available", feature.label() + " is not available yet, so it cannot be switched.");
        }
        if (in == null || in.enabled() == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose on or off.", Map.of("enabled", "Choose on or off."));
        }
        String reason = in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 5) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why you are switching it.",
                    Map.of("reason", "Write the reason (at least 5 characters)."));
        }
        if (reason.length() > 500) {
            reason = reason.substring(0, 500);
        }
        Saved before = saved(tenantId).get(feature.key());
        boolean wasOn = before == null || before.enabled();
        Instant now = clock.instant();
        String finalReason = reason;
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into feature_switches (tenant_id, feature, enabled, reason, changed_by_name, changed_at) values (?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id, feature) do update set enabled = excluded.enabled, reason = excluded.reason,
                        changed_by_name = excluded.changed_by_name, changed_at = excluded.changed_at""",
                    tenantId, feature.key(), in.enabled(), finalReason, actor.name(), Timestamp.from(now));
            String summary = (in.enabled() ? "Switched on " : "Switched off ") + feature.label().toLowerCase() + " for " + tenant.getName();
            audit.record(new AuditService.Entry(tenantId, actor, "FEATURE_SWITCHED", "tenant", tenantId, summary,
                    Map.of("feature", feature.key(), "enabled", wasOn),
                    Map.of("feature", feature.key(), "enabled", in.enabled(), "reason", finalReason)));
        });
        return view(feature, new Saved(in.enabled(), finalReason, actor.name(), now));
    }

    static FeatureView view(Feature feature, Saved saved) {
        boolean enabled = feature.available() && (saved == null || saved.enabled());
        String reason = saved == null ? null : saved.reason();
        String changedBy = saved == null ? null : saved.changedByName();
        Instant changedAt = saved == null ? null : saved.changedAt();
        String label = feature.available() ? null : "Not available yet";
        return new FeatureView(
                feature.key(),
                feature.label(),
                feature.description(),
                feature.available(),
                enabled,
                label,
                reason,
                changedBy,
                changedAt);
    }

    static Feature feature(String key) {
        String wanted = key == null ? "" : key.trim().toUpperCase();
        for (Feature feature : FEATURES) {
            if (feature.key().equals(wanted)) {
                return feature;
            }
        }
        throw ApiException.notFound();
    }

    private Tenant university(UUID tenantId) {
        Tenant tenant = tenants.findById(tenantId).orElseThrow(ApiException::notFound);
        if (tenant.isPlatform()) {
            throw ApiException.notFound();
        }
        return tenant;
    }

    private Map<String, Saved> saved(UUID tenantId) {
        Map<String, Saved> out = new HashMap<>();
        jdbc.query("select feature, enabled, reason, changed_by_name, changed_at from feature_switches where tenant_id = ?",
                row -> {
                    Saved saved = new Saved(row.getBoolean(2), row.getString(3), row.getString(4), row.getTimestamp(5).toInstant());
                    out.put(row.getString(1), saved);
                },
                tenantId);
        return out;
    }
}
