package com.odel.academic.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.academic.dto.CloseDtos.SemesterFee;
import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** payment-service (B11): each semester's fee. Only the amount: the fee split is never shown to university staff. */
@Component
public class PaymentsClient {
    private final InternalClient internal;
    private final ObjectMapper json = new ObjectMapper();

    public PaymentsClient(InternalClient internal) {
        this.internal = internal;
    }

    public SemesterFee fee(UUID semesterId) {
        return internal.get(InternalClient.Service.PAYMENTS, "/internal/payments/semesters/" + semesterId + "/fee", SemesterFee.class);
    }

    /** Sets the semester's fee; payment-service's refusal (for example below the centre's share) comes back as fields.fee. */
    public SemesterFee setFee(UUID semesterId, BigDecimal amount, String setByName) {
        Map<String, Object> body = new HashMap<>();
        body.put("amount", amount);
        body.put("setByName", setByName);
        try {
            return internal.put(InternalClient.Service.PAYMENTS, "/internal/payments/semesters/" + semesterId + "/fee", body, SemesterFee.class);
        } catch (ApiException e) {
            if (e.status() != HttpStatus.BAD_REQUEST) {
                throw e;
            }
            String message = refusalMessage(e.getMessage());
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", message, Map.of("fee", message));
        }
    }

    private String refusalMessage(String body) {
        try {
            JsonNode node = json.readTree(body);
            return node.path("message").asText("Check the fee and try again.");
        } catch (Exception e) {
            return "Check the fee and try again.";
        }
    }
}
