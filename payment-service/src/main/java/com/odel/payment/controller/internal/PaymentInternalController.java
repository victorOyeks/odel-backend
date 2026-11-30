package com.odel.payment.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.payment.dto.PaymentDtos.*;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFee;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFeeIn;
import com.odel.payment.service.InternalService;
import com.odel.payment.service.SemesterFeeService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Called by other services only (X-Internal-Key; the university in X-Odel-Tenant-Id): registration (fee block), dashboards. */
@RestController
@RequestMapping("/internal/payments")
public class PaymentInternalController {
    private final InternalService internal;
    private final SemesterFeeService semesterFees;

    public PaymentInternalController(InternalService internal, SemesterFeeService semesterFees) {
        this.internal = internal;
        this.semesterFees = semesterFees;
    }

    /** academic-service (B11): a semester's fee (its own, else the university's). */
    @GetMapping("/semesters/{semesterId}/fee")
    public SemesterFee semesterFee(@PathVariable UUID semesterId) {
        TenantContext.require();
        return semesterFees.fee(semesterId);
    }

    /** academic-service (B11): the director sets the fee when opening a semester. */
    @PutMapping("/semesters/{semesterId}/fee")
    public SemesterFee setSemesterFee(@PathVariable UUID semesterId, @RequestBody SemesterFeeIn body) {
        TenantContext.require();
        return semesterFees.set(semesterId, body);
    }

    @GetMapping("/fee-status")
    public FeeStatus feeStatus(@RequestParam(required = false) UUID studentId, @RequestParam(required = false) UUID userId,
                               @RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return internal.feeStatus(studentId, userId, semesterId);
    }

    @PostMapping({"/fee-status/bulk", "/fee-statuses"})
    public Items<FeeStatus> feeStatuses(@RequestBody FeeStatusesRequest body) {
        TenantContext.require();
        return internal.feeStatuses(body);
    }

    @GetMapping("/summary")
    public InternalSummary summary(@RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return internal.summary(semesterId);
    }
}
