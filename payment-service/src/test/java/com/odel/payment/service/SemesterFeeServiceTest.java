package com.odel.payment.service;

import com.odel.payment.repository.FeeSettingsRepository.Settings;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** B11: a semester's own fee is ₦1,000 to ₦1,000,000 and never below the centre's share. */
class SemesterFeeServiceTest {
    final Settings settings = new Settings(UUID.randomUUID(), 1_500_000, 300_000, null, null, null, null, null, null, null, null, null);

    @Test
    void theFeeMustBeInRangeAndCoverTheCentresShare() {
        assertThat(SemesterFeeService.problem(new BigDecimal("15000"), settings)).isNull();
        assertThat(SemesterFeeService.problem(null, settings)).isEqualTo("Enter the fee in naira (for example 15000).");
        assertThat(SemesterFeeService.problem(new BigDecimal("500"), settings)).isEqualTo("The fee must be between ₦1,000 and ₦1,000,000.");
        assertThat(SemesterFeeService.problem(new BigDecimal("2000"), settings))
                .isEqualTo("The fee cannot be below ₦3,000. Ask the provider if it must be lower.");
    }
}
