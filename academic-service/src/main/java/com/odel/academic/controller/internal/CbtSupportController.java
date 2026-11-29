package com.odel.academic.controller.internal;

import com.odel.academic.dto.CentreDtos.CbtCentres;
import com.odel.academic.service.CentreService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For cbt-service (B5): centres with their "Runs CBT" switch and rooms (seats, computers). Internal key only. */
@RestController
@RequestMapping("/internal/academic/cbt")
public class CbtSupportController {
    private final CentreService centres;

    public CbtSupportController(CentreService centres) {
        this.centres = centres;
    }

    @GetMapping("/centres")
    public CbtCentres centres() {
        TenantContext.require();
        return centres.cbtCentres();
    }
}
