package com.odel.centre.controller.internal;

import com.odel.centre.service.AttendanceService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

/** For reporting-service (activity): every attendance mark made or changed since a time (docs/api-b7-centres.md section 12). */
@RestController
@RequestMapping("/internal/centre")
public class CentreInternalController {
    private final AttendanceService attendance;

    public CentreInternalController(AttendanceService attendance) {
        this.attendance = attendance;
    }

    @GetMapping("/attendance")
    public Map<String, Object> attendance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since) {
        TenantContext.require();
        return attendance.marksSince(since);
    }
}
