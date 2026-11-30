package com.odel.payment.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** /internal/payments/semesters/{id}/fee (B11): a semester's own fee, set by the ODeL director when the semester is opened. */
public final class SemesterFeeDtos {
    private SemesterFeeDtos() {}

    /** own: false when the semester follows the university's fee. Only the amount: never the split. */
    public record SemesterFee(UUID semesterId, BigDecimal amount, String amountLabel, boolean own) {}

    public record SemesterFeeIn(BigDecimal amount, String setByName) {}
}
