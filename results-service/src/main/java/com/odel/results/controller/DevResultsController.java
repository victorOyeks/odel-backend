package com.odel.results.controller;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.FakePortal;
import com.odel.results.client.PortalGateway;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.service.ResultsJobs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Dev profile only: the fake portal's "course not on the portal" list, and running the jobs now (as if at a given time). */
@RestController
@RequestMapping("/api/v1/dev/results")
@ConditionalOnProperty(name = "odel.results.dev-endpoints", havingValue = "true")
public class DevResultsController {
    private final PortalGateway portal;
    private final ResultsJobs jobs;
    private final Clock clock;

    public DevResultsController(PortalGateway portal, ResultsJobs jobs, Clock clock) {
        this.portal = portal;
        this.jobs = jobs;
        this.clock = clock;
    }

    @PutMapping("/portal")
    public Map<String, Object> portal(@RequestBody PortalIn in) {
        if (!(portal instanceof FakePortal f)) throw new ApiException(HttpStatus.CONFLICT, "not_fake", "The portal is not the fake one here.");
        f.unknownCourses(new HashSet<>(in.unknownCourses() == null ? List.of() : in.unknownCourses()));
        return Map.of("unknownCourses", f.unknownCourses());
    }

    @PostMapping("/jobs/run")
    public JobsRun run(@RequestBody(required = false) JobsIn in) {
        if (TenantContext.current().equals(TenantContext.NONE)) throw new ApiException(HttpStatus.BAD_REQUEST, "no_university", "Call this on a university's host.");
        ResultsJobs.Ran r = jobs.run(in == null || in.now() == null ? clock.instant() : in.now());
        return new JobsRun(r.published(), r.retried(), Map.of());
    }
}
