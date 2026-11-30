package com.odel.live.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.live.service.ReportingFeed;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Called by other services only (X-Internal-Key; the university in X-Odel-Tenant-Id): reporting-service (B7). Read only. */
@RestController
@RequestMapping("/internal/live")
public class LiveInternalController {
    private final ReportingFeed feed;

    public LiveInternalController(ReportingFeed feed) {
        this.feed = feed;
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
