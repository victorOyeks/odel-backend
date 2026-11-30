package com.odel.results.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.dto.CloseDtos.CloseData;
import com.odel.results.service.CloseDataService;
import com.odel.results.service.InternalResultsService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** For B7 (centres, dashboards), B8 (coursework) and academic-service (weights). Internal key only; the university in X-Odel-Tenant-Id. */
@RestController
@RequestMapping("/internal/results")
public class ResultsInternalController {
    private final InternalResultsService internal;
    private final com.odel.results.service.OverviewService overview;
    private final CloseDataService closeData;

    public ResultsInternalController(InternalResultsService internal, com.odel.results.service.OverviewService overview, CloseDataService closeData) {
        this.internal = internal;
        this.overview = overview;
        this.closeData = closeData;
    }

    /** academic-service (B11): a semester's sheets, open change requests, open Incomplete grades and every student's outcome. */
    @GetMapping("/semesters/{semesterId}/close")
    public CloseData close(@PathVariable UUID semesterId) {
        TenantContext.require();
        return closeData.closeData(semesterId);
    }

    /** reporting-service (B7): sheets of the results semester and pass counts of its published ones. */
    @GetMapping("/overview")
    public Overview overview(@RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return overview.overview(semesterId);
    }

    @GetMapping("/students/{studentId}")
    public StudentResults student(@PathVariable UUID studentId) {
        TenantContext.require();
        return internal.student(studentId);
    }

    @GetMapping("/courses/{courseId}")
    public CourseResults course(@PathVariable UUID courseId, @RequestParam UUID semesterId) {
        TenantContext.require();
        return internal.course(courseId, semesterId);
    }

    @GetMapping("/centres/{centreId}")
    public CentreResults centre(@PathVariable UUID centreId, @RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return internal.centre(centreId, semesterId);
    }

    @PutMapping("/ca")
    public CaApplied ca(@RequestBody CaIn in) {
        TenantContext.require();
        return internal.ca(in);
    }

    @GetMapping("/scores-exist")
    public ScoresExist scoresExist(@RequestParam UUID sessionId, @RequestParam(required = false) UUID programmeId) {
        TenantContext.require();
        return internal.scoresExist(sessionId, programmeId);
    }
}
