package com.odel.payment.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** /internal/payments/semesters/{id}/fee (B11): the provider's platform fee for a semester, read-only for universities. */
public final class SemesterFeeDtos {
    private SemesterFeeDtos() {}

    /** The university's fee as the provider set it. Only the amount: never the split. */
    public record SemesterFee(UUID semesterId, BigDecimal amount, String amountLabel) {}

    public record SnapshotIn(String byName) {}
}
