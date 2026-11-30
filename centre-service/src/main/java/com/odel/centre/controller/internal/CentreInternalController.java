package com.odel.centre.controller.internal;

import com.odel.centre.service.AttendanceService;
import com.odel.centre.service.SemesterCloseService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

/** For reporting-service (activity, docs/api-b7-centres.md section 12) and academic-service (B11 semester close). */
@RestController
@RequestMapping("/internal/centre")
public class CentreInternalController {
    private final AttendanceService attendance;
    private final SemesterCloseService semesterClose;

    public CentreInternalController(AttendanceService attendance, SemesterCloseService semesterClose) {
        this.attendance = attendance;
        this.semesterClose = semesterClose;
    }

    /** academic-service (B11): scheduled tutorials of the semester after the close (the close check). */
    @GetMapping("/semesters/{semesterId}/upcoming")
    public SemesterCloseService.Upcoming upcoming(@PathVariable java.util.UUID semesterId,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant after) {
        TenantContext.require();
        return semesterClose.upcoming(semesterId, after);
    }

    /** academic-service (B11): the semester is closed; its tutorials after the close are cancelled. */
    @PostMapping("/semesters/{semesterId}/cancel-upcoming")
    public SemesterCloseService.Cancelled cancelUpcoming(@PathVariable java.util.UUID semesterId, @RequestBody SemesterCloseService.CancelIn body) {
        TenantContext.require();
        return semesterClose.cancelAfter(semesterId, body);
    }

    @GetMapping("/attendance")
    public Map<String, Object> attendance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since) {
        TenantContext.require();
        return attendance.marksSince(since);
    }
}
