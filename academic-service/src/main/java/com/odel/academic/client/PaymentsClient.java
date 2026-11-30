package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.SemesterFee;
import com.odel.common.internal.InternalClient;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * payment-service (B11): the platform fee for a semester. It is the provider's setting: universities only read it, and a snapshot is
 * recorded when a semester opens. Only the amount, never the split.
 */
@Component
public class PaymentsClient {
    private final InternalClient internal;

    public PaymentsClient(InternalClient internal) {
        this.internal = internal;
    }

    public SemesterFee fee(UUID semesterId) {
        return internal.get(InternalClient.Service.PAYMENTS, "/internal/payments/semesters/" + semesterId + "/fee", SemesterFee.class);
    }

    /** Records the fee in force when the semester opens (for the record only). */
    public SemesterFee snapshot(UUID semesterId, String byName) {
        Map<String, Object> body = Map.of("byName", byName);
        return internal.post(InternalClient.Service.PAYMENTS, "/internal/payments/semesters/" + semesterId + "/fee-snapshot", body, SemesterFee.class);
    }
}
