package com.odel.payment.controller.internal;

import com.odel.payment.config.PaymentProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

/** The provider console's platform health (tenant-service, B10 SA-06): is Paystack reachable, and when did its last webhook arrive. */
@RestController
public class PaymentHealthController {
    public record Health(String mode, Boolean reachable, Instant lastWebhookAt, String message) {}

    private final PaymentProperties props;
    private final JdbcTemplate jdbc;
    private final RestClient http;

    public PaymentHealthController(PaymentProperties props, JdbcTemplate jdbc) {
        this.props = props;
        this.jdbc = jdbc;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @GetMapping("/internal/payments/health")
    public Health health() {
        Timestamp last = jdbc.queryForObject("select max(received_at) from webhook_events", Timestamp.class);
        Instant lastWebhookAt = last == null ? null : last.toInstant();
        if (!"paystack".equalsIgnoreCase(props.mode())) {
            return new Health(props.mode(), true, lastWebhookAt, "Payments use the stand-in gateway (no real money).");
        }
        boolean reachable = paystackAnswers();
        String message = reachable ? null : "Paystack did not answer within 3 seconds.";
        return new Health(props.mode(), reachable, lastWebhookAt, message);
    }

    /** Any answer from Paystack's API (even "unauthorised") means it is reachable. */
    private boolean paystackAnswers() {
        try {
            http.get().uri(props.baseUrl()).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
