package com.odel.payment.service;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFee;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFeeIn;
import com.odel.payment.repository.FeeSettingsRepository.Settings;
import com.odel.payment.repository.SemesterFeeRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Each semester's own fee (B11): academic-service sets it when the director opens a semester; it defaults to the previous one. */
@Service
public class SemesterFeeService {
    private static final long MIN_KOBO = 1_000L * 100;
    private static final long MAX_KOBO = 1_000_000L * 100;
    private final SemesterFeeRepository semesterFees;
    private final FeeService feeService;
    private final Clock clock;

    public SemesterFeeService(SemesterFeeRepository semesterFees, FeeService feeService, Clock clock) {
        this.semesterFees = semesterFees;
        this.feeService = feeService;
        this.clock = clock;
    }

    /** The semester's fee: its own, else the university's. */
    public SemesterFee fee(UUID semesterId) {
        Optional<Long> own = semesterFees.find(TenantContext.require(), semesterId);
        long amountKobo = feeService.amountKobo(semesterId);
        return new SemesterFee(semesterId, Money.naira(amountKobo), Money.label(amountKobo), own.isPresent());
    }

    /** Sets the semester's fee: ₦1,000 to ₦1,000,000, and never below the centre's share. */
    public SemesterFee set(UUID semesterId, SemesterFeeIn in) {
        UUID tenantId = TenantContext.require();
        String problem = problem(in.amount(), feeService.settings(tenantId));
        if (problem != null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problem, Map.of("fee", problem));
        }
        semesterFees.save(tenantId, semesterId, Money.kobo(in.amount()), in.setByName(), clock.instant());
        return fee(semesterId);
    }

    /** Null when the amount is fine; else the message for the fee field. */
    static String problem(BigDecimal amount, Settings settings) {
        if (amount == null) {
            return "Enter the fee in naira (for example 15000).";
        }
        long kobo = Money.kobo(amount);
        if (kobo < MIN_KOBO || kobo > MAX_KOBO) {
            return "The fee must be between ₦1,000 and ₦1,000,000.";
        }
        if (kobo < settings.centreShareKobo()) {
            return "The fee cannot be below " + Money.label(settings.centreShareKobo()) + ". Ask the provider if it must be lower.";
        }
        return null;
    }
}
