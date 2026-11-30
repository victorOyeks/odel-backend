package com.odel.reporting.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.dto.ViewDtos.ActivityList;
import com.odel.reporting.dto.ViewDtos.CentreActivity;
import com.odel.reporting.service.ActivityService;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** The interface centre-service reads (X-Internal-Key; the university in X-Odel-Tenant-Id): activity per student, a centre's summary. */
@RestController
@RequestMapping("/internal/reporting/activity")
public class ReportingInternalController {
    private final ActivityService activity;

    public ReportingInternalController(ActivityService activity) {
        this.activity = activity;
    }

    @GetMapping("/students")
    public ActivityList students(@RequestParam(required = false) UUID centreId, @RequestParam(required = false) String ids) {
        TenantContext.require();
        List<UUID> list = ids == null || ids.isBlank() ? null : Arrays.stream(ids.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(UUID::fromString).toList();
        return activity.students(centreId, list);
    }

    @GetMapping("/centres/{centreId}/summary")
    public CentreActivity centre(@PathVariable UUID centreId) {
        TenantContext.require();
        return activity.centre(centreId);
    }
}
