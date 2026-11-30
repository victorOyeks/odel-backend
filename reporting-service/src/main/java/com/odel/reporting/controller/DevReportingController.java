package com.odel.reporting.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.service.AccessService;
import com.odel.reporting.service.FixtureService;
import com.odel.reporting.service.RefreshService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

/** Dev profile only: refresh now without the rate limit (optionally as the night run, or as if at a given time), and the 3,500-student fixture. */
@RestController
@RequestMapping("/api/v1/dev/reporting")
@ConditionalOnProperty(name = "odel.reporting.dev-endpoints", havingValue = "true")
public class DevReportingController {
    private final RefreshService refresh;
    private final FixtureService fixture;
    private final AccessService access;

    public DevReportingController(RefreshService refresh, FixtureService fixture, AccessService access) {
        this.refresh = refresh;
        this.fixture = fixture;
        this.access = access;
    }

    @PostMapping("/refresh")
    public DevRefreshed refresh(CurrentUserArg.Holder cu, @RequestBody(required = false) DevRefreshIn in) {
        access.scope(cu.user());
        RefreshService.Done d = refresh.refresh("DEV", in != null && Boolean.TRUE.equals(in.nightly()), "Dev", in == null ? null : in.at());
        return new DevRefreshed(d.computedAt(), d.durationMs(), d.students());
    }

    @PostMapping("/fixture")
    public DevRefreshed fixture(CurrentUserArg.Holder cu, @RequestBody(required = false) FixtureIn in) {
        access.scope(cu.user());
        FixtureService.Made m = fixture.fill(in);
        return new DevRefreshed(m.computedAt(), m.durationMs(), m.students());
    }
}
