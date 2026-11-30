package com.odel.exam.controller;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.ExamDtos.PaperView;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.service.ExamJobs;
import com.odel.exam.service.PaperService;
import com.odel.exam.service.SubmissionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Dev profile only: cbt-service's internal calls through the gateway (no session; the university from the host), for the journey test
 * and the load test, and running the scripts-ready job now.
 */
@RestController
@RequestMapping("/api/v1/dev/exam")
@ConditionalOnProperty(name = "odel.exam.dev-endpoints", havingValue = "true")
public class DevExamController {
    private final PaperService papers;
    private final SubmissionService submissions;
    private final ExamJobs jobs;
    private final com.odel.exam.service.ProctorJobs proctorJobs;

    public DevExamController(PaperService papers, SubmissionService submissions, ExamJobs jobs, com.odel.exam.service.ProctorJobs proctorJobs) {
        this.proctorJobs = proctorJobs;
        this.papers = papers;
        this.submissions = submissions;
        this.jobs = jobs;
    }

    static void tenant() {
        if (TenantContext.current().equals(TenantContext.NONE) || TenantContext.current().equals(TenantContext.PLATFORM_TENANT_ID)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "no_university", "Call this on a university's host.");
        }
    }

    @PostMapping("/papers")
    public PaperView paper(@RequestBody PaperIn in) {
        tenant();
        return papers.candidatePaper(in.examId(), in.studentId(), in.variant(), in.attemptId());
    }

    @PostMapping("/submissions")
    public SubmissionResult submit(@RequestBody SubmissionIn in) {
        tenant();
        return submissions.submit(in);
    }

    @PostMapping("/absences")
    public AbsencesResult absences(@RequestBody AbsencesIn in) {
        tenant();
        return submissions.absences(in);
    }

    @PostMapping("/jobs/run")
    public Map<String, Integer> run(@RequestBody(required = false) Map<String, Integer> in) {
        int after = in == null || in.get("after") == null ? 60 : in.get("after");
        return Map.of("scriptsReady", jobs.run(after));
    }

    /** B10: runs the proctoring jobs now (time-up submissions, deleting photos past their keep period). */
    @PostMapping("/proctoring/jobs/run")
    public Map<String, Integer> runProctoring() {
        tenant();
        int submitted = proctorJobs.submitTimedOut();
        int deleted = proctorJobs.deleteOldPhotos();
        return Map.of("submitted", submitted, "photosDeleted", deleted);
    }
}
