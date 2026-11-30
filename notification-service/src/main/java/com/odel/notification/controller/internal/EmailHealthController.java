package com.odel.notification.controller.internal;

import com.odel.common.OdelProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** The provider console's platform health (tenant-service, B10 SA-06): the last email sent and how many sent and failed in 24 hours. */
@RestController
public class EmailHealthController {
    public record Health(String mode, Instant lastSentAt, Long sentLast24h, Long failedLast24h) {}

    private final OdelProperties props;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public EmailHealthController(OdelProperties props, JdbcTemplate jdbc, Clock clock) {
        this.props = props;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/internal/notifications/health/email")
    public Health health() {
        Timestamp since = Timestamp.from(clock.instant().minus(Duration.ofHours(24)));
        Timestamp last = jdbc.queryForObject("select max(sent_at) from outbound_messages where channel = 'EMAIL' and status = 'SENT'", Timestamp.class);
        Long sent = jdbc.queryForObject("select count(*) from outbound_messages where channel = 'EMAIL' and status = 'SENT' and created_at >= ?",
                Long.class, since);
        Long failed = jdbc.queryForObject("select count(*) from outbound_messages where channel = 'EMAIL' and status = 'FAILED' and created_at >= ?",
                Long.class, since);
        String mode = props.mail() == null ? null : props.mail().mode();
        Instant lastSentAt = last == null ? null : last.toInstant();
        return new Health(mode, lastSentAt, sent, failed);
    }
}
