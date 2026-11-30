package com.odel.payment.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFee;
import com.odel.payment.repository.SemesterFeeRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.UUID;

/**
 * B11: the platform fee for a semester is the provider's (fee settings, set from the console); a university never sets it. When a
 * semester is opened, academic-service asks for a snapshot of the fee at that moment, kept for the record only.
 */
@Service
public class SemesterFeeService {
    private final SemesterFeeRepository semesterFees;
    private final FeeService feeService;
    private final Clock clock;

    public SemesterFeeService(SemesterFeeRepository semesterFees, FeeService feeService, Clock clock) {
        this.semesterFees = semesterFees;
        this.feeService = feeService;
        this.clock = clock;
    }

    /** The university's current fee (what a student pays for the semester). */
    public SemesterFee fee(UUID semesterId) {
        long amountKobo = feeService.settings(TenantContext.require()).feeKobo();
        return new SemesterFee(semesterId, Money.naira(amountKobo), Money.label(amountKobo));
    }

    /** Records the current fee against the semester (a snapshot; taking it again replaces it). */
    public SemesterFee snapshot(UUID semesterId, String byName) {
        SemesterFee fee = fee(semesterId);
        semesterFees.save(TenantContext.require(), semesterId, Money.kobo(fee.amount()), byName, clock.instant());
        return fee;
    }
}
