package com.odel.academic.controller.internal;

import com.odel.academic.dto.GradingInternalDtos.GradingInForce;
import com.odel.academic.service.GradingInForceService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** For results-service (B6): the grading rules in force for a session per programme, and where each course belongs. Internal key only. */
@RestController
@RequestMapping("/internal/academic")
public class GradingInternalController {
    private final GradingInForceService grading;

    public GradingInternalController(GradingInForceService grading) {
        this.grading = grading;
    }

    @GetMapping("/grading")
    public GradingInForce grading(@RequestParam(required = false) UUID sessionId) {
        TenantContext.require();
        return grading.inForce(sessionId);
    }
}
