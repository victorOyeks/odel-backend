package com.odel.tenant.service;

import com.odel.common.internal.InternalClient;
import com.odel.tenant.config.HealthProperties;
import com.odel.tenant.config.HealthProperties.Target;
import com.odel.tenant.dto.OperationsDtos.EmailHealth;
import com.odel.tenant.dto.OperationsDtos.PaymentsHealth;
import com.odel.tenant.dto.OperationsDtos.PlatformHealth;
import com.odel.tenant.dto.OperationsDtos.ServiceHealth;
import com.odel.tenant.dto.OperationsDtos.VideoHealth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SA-06 platform health. Every minute each service's /actuator/health is asked (2 seconds at most) and the answer is added to that
 * service's row for the hour; uptime is the share of checks that answered "up" over the last 24 hours and 30 days. Video, payments and
 * email are asked of the service that uses them (Bunny Stream reachable, Paystack reachable and the last webhook, the last email sent and
 * the failures). No SMS: the platform sends none.
 */
@Service
public class PlatformHealthService {
    private static final Logger log = LoggerFactory.getLogger(PlatformHealthService.class);
    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH);

    record Check(String service, boolean up, int millis) {}

    record Totals(long checks24h, long up24h, long checks30d, long up30d) {}

    record Last(boolean up, Integer millis, Instant checkedAt) {}

    public record Payments(String mode, Boolean reachable, Instant lastWebhookAt, String message) {}

    public record Email(String mode, Instant lastSentAt, Long sentLast24h, Long failedLast24h) {}

    public record Video(String mode, Boolean reachable, String message) {}

    private final HealthProperties props;
    private final JdbcTemplate jdbc;
    private final InternalClient internal;
    private final Clock clock;
    private final RestClient http;

    public PlatformHealthService(HealthProperties props, JdbcTemplate jdbc, InternalClient internal, Clock clock) {
        this.props = props;
        this.jdbc = jdbc;
        this.internal = internal;
        this.clock = clock;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    /** The minute check (when the job is on). */
    @Scheduled(initialDelay = 20_000, fixedDelay = 60_000)
    public void scheduledCheck() {
        if (!props.jobsEnabled()) {
            return;
        }
        try {
            checkNow();
        } catch (RuntimeException e) {
            log.warn("Health check failed: {}", e.getMessage());
        }
    }

    /** Asks every service now and adds the answers to this hour's rows; rows older than 35 days are removed. */
    public void checkNow() {
        List<Check> checks = new ArrayList<>();
        for (Target target : props.services()) {
            checks.add(check(target));
        }
        Instant now = clock.instant();
        Timestamp hour = Timestamp.from(now.truncatedTo(ChronoUnit.HOURS));
        Timestamp at = Timestamp.from(now);
        List<Object[]> rows = new ArrayList<>();
        for (Check check : checks) {
            int up = check.up() ? 1 : 0;
            rows.add(new Object[]{check.service(), hour, up, check.up(), check.millis(), at});
        }
        jdbc.batchUpdate("""
                insert into health_hours (service, hour, checks, up, last_up, last_ms, last_checked_at) values (?, ?, 1, ?, ?, ?, ?)
                on conflict (service, hour) do update set checks = health_hours.checks + 1, up = health_hours.up + excluded.up,
                    last_up = excluded.last_up, last_ms = excluded.last_ms, last_checked_at = excluded.last_checked_at""", rows);
        jdbc.update("delete from health_hours where hour < ?", Timestamp.from(now.minus(Duration.ofDays(35))));
    }

    private Check check(Target target) {
        long started = System.nanoTime();
        boolean up;
        try {
            Map<?, ?> answer = http.get().uri(target.url() + "/actuator/health").retrieve().body(Map.class);
            up = answer != null && "UP".equals(answer.get("status"));
        } catch (RuntimeException e) {
            up = false;
        }
        int millis = (int) ((System.nanoTime() - started) / 1_000_000);
        return new Check(target.name(), up, millis);
    }

    /** SA-06: each service with its uptime, then video, payments and email. */
    public PlatformHealth view() {
        Instant now = clock.instant();
        Map<String, Totals> totals = totals(now);
        Map<String, Last> lasts = lasts();
        List<ServiceHealth> services = new ArrayList<>();
        boolean allUp = true;
        for (Target target : props.services()) {
            Totals total = totals.get(target.name());
            Last last = lasts.get(target.name());
            boolean up = last != null && last.up();
            if (!up) {
                allUp = false;
            }
            services.add(serviceHealth(target, total, last));
        }
        VideoHealth video = video();
        PaymentsHealth payments = payments(now);
        EmailHealth email = email(now);
        boolean outsideOk = !Boolean.FALSE.equals(video.reachable()) && !Boolean.FALSE.equals(payments.reachable());
        String overall = allUp && outsideOk ? "OK" : "DEGRADED";
        String overallLabel = overall.equals("OK") ? "All systems working" : "Something needs attention";
        if (lasts.isEmpty()) {
            overall = "UNKNOWN";
            overallLabel = "Not checked yet. The first check runs within a minute.";
        }
        return new PlatformHealth(overall, overallLabel, now, services, video, payments, email);
    }

    static ServiceHealth serviceHealth(Target target, Totals total, Last last) {
        Double day = total == null ? null : uptime(total.checks24h(), total.up24h());
        Double month = total == null ? null : uptime(total.checks30d(), total.up30d());
        boolean up = last != null && last.up();
        Integer millis = last == null ? null : last.millis();
        Instant checkedAt = last == null ? null : last.checkedAt();
        return new ServiceHealth(target.name(), target.label(), up, day, month, millis, checkedAt);
    }

    /** The share of checks that answered "up", as a percentage with one decimal; null when nothing was checked. */
    static Double uptime(long checks, long up) {
        if (checks <= 0) {
            return null;
        }
        double percent = 100.0 * up / checks;
        return Math.round(percent * 10) / 10.0;
    }

    private Map<String, Totals> totals(Instant now) {
        Timestamp day = Timestamp.from(now.minus(Duration.ofHours(24)));
        Timestamp month = Timestamp.from(now.minus(Duration.ofDays(30)));
        Map<String, Totals> out = new HashMap<>();
        jdbc.query("""
                select service,
                       coalesce(sum(checks) filter (where hour >= ?), 0), coalesce(sum(up) filter (where hour >= ?), 0),
                       sum(checks), sum(up)
                from health_hours where hour >= ? group by service""",
                row -> {
                    out.put(row.getString(1), new Totals(row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5)));
                },
                day, day, month);
        return out;
    }

    private Map<String, Last> lasts() {
        Map<String, Last> out = new HashMap<>();
        jdbc.query("""
                select distinct on (service) service, last_up, last_ms, last_checked_at
                from health_hours order by service, hour desc""",
                row -> {
                    Integer millis = (Integer) row.getObject(3);
                    out.put(row.getString(1), new Last(row.getBoolean(2), millis, row.getTimestamp(4).toInstant()));
                });
        return out;
    }

    private VideoHealth video() {
        try {
            Video answer = internal.getAt(props.contentUrl(), "/internal/content/health/video", Video.class);
            return new VideoHealth(answer.mode(), answer.reachable(), answer.message());
        } catch (RuntimeException e) {
            return new VideoHealth(null, null, "Could not ask the content service. It may be restarting.");
        }
    }

    private PaymentsHealth payments(Instant now) {
        try {
            Payments answer = internal.get(InternalClient.Service.PAYMENTS, "/internal/payments/health", Payments.class);
            return new PaymentsHealth(answer.mode(), answer.reachable(), answer.lastWebhookAt(), label(answer.lastWebhookAt(), now), answer.message());
        } catch (RuntimeException e) {
            return new PaymentsHealth(null, null, null, null, "Could not ask the payment service. It may be restarting.");
        }
    }

    private EmailHealth email(Instant now) {
        try {
            Email answer = internal.get(InternalClient.Service.NOTIFICATION, "/internal/notifications/health/email", Email.class);
            String message = null;
            if (answer.failedLast24h() != null && answer.failedLast24h() > 0) {
                message = answer.failedLast24h() + " emails failed in the last 24 hours.";
            }
            return new EmailHealth(answer.mode(), answer.lastSentAt(), label(answer.lastSentAt(), now), answer.sentLast24h(), answer.failedLast24h(), message);
        } catch (RuntimeException e) {
            return new EmailHealth(null, null, null, null, null, "Could not ask the notification service. It may be restarting.");
        }
    }

    static String label(Instant at, Instant now) {
        if (at == null) {
            return "Never";
        }
        return WHEN.format(at.atZone(LAGOS)).replace("AM", "am").replace("PM", "pm");
    }
}
