package com.odel.live.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.live.service.ReportingFeed;
import com.odel.live.service.SemesterCloseService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

/** Called by other services only (X-Internal-Key; the university in X-Odel-Tenant-Id): reporting-service (B7), academic-service (B11). */
@RestController
@RequestMapping("/internal/live")
public class LiveInternalController {
    private final ReportingFeed feed;
    private final SemesterCloseService semesterClose;

    public LiveInternalController(ReportingFeed feed, SemesterCloseService semesterClose) {
        this.feed = feed;
        this.semesterClose = semesterClose;
    }

    /** academic-service (B11): scheduled classes of the semester after the close (the close check). */
    @GetMapping("/semesters/{semesterId}/upcoming")
    public SemesterCloseService.Upcoming upcoming(@PathVariable UUID semesterId,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant after) {
        TenantContext.require();
        return semesterClose.upcoming(semesterId, after);
    }

    /** academic-service (B11): the semester is closed; its classes after the close are cancelled. */
    @PostMapping("/semesters/{semesterId}/cancel-upcoming")
    public SemesterCloseService.Cancelled cancelUpcoming(@PathVariable UUID semesterId, @RequestBody SemesterCloseService.CancelIn body) {
        TenantContext.require();
        return semesterClose.cancelAfter(semesterId, body);
    }

    @GetMapping("/classes")
    public ReportingFeed.Classes classes(@RequestParam UUID semesterId) {
        TenantContext.require();
        return feed.classes(semesterId);
    }

    @GetMapping("/attendance")
    public ReportingFeed.Attendances attendance(@RequestParam UUID semesterId) {
        TenantContext.require();
        return feed.attendance(semesterId);
    }
}
