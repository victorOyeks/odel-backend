package com.odel.tenant.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** B10 provider console bodies: feature switches (SA-07), platform health (SA-06) and the universities list with search (SA-01). */
public final class OperationsDtos {
    private OperationsDtos() {}

    // ---- feature switches

    public record FeatureView(
            String key,
            String label,
            String description,
            boolean available,
            boolean enabled,
            String availabilityLabel,
            String reason,
            String changedBy,
            Instant changedAt) {}

    public record Features(UUID tenantId, String university, List<FeatureView> items) {}

    public record FeatureIn(Boolean enabled, String reason) {}

    /** What services read (GET /internal/tenants/{id}/features). */
    public record Switches(Map<String, Boolean> features) {}

    // ---- platform health

    public record ServiceHealth(
            String name,
            String label,
            boolean up,
            Double uptime24h,
            Double uptime30d,
            Integer responseMs,
            Instant lastCheckedAt) {}

    /** Bunny Stream (video), as content-service sees it. */
    public record VideoHealth(String mode, Boolean reachable, String message) {}

    /** Paystack (payments), as payment-service sees it. */
    public record PaymentsHealth(String mode, Boolean reachable, Instant lastWebhookAt, String lastWebhookLabel, String message) {}

    /** Email (Brevo), as notification-service sees it. */
    public record EmailHealth(String mode, Instant lastSentAt, String lastSentLabel, Long sentLast24h, Long failedLast24h, String message) {}

    public record PlatformHealth(
            String overall,
            String overallLabel,
            Instant checkedAt,
            List<ServiceHealth> services,
            VideoHealth video,
            PaymentsHealth payments,
            EmailHealth email) {}

    // ---- universities list (SA-01) with search and status

    public record UniversityPage(List<PlatformDtos.TenantRow> items, int page, int size, long total, Map<String, Long> counts) {}
}
