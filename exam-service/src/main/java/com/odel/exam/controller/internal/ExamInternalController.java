package com.odel.exam.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.ExamDtos.PaperView;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.service.InternalService;
import com.odel.exam.service.PaperService;
import com.odel.exam.service.SubmissionService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** For cbt-service (papers, submissions, absences, exam definitions) and B6 (results). Internal key only; the university in X-Odel-Tenant-Id. */
@RestController
@RequestMapping("/internal/exam")
public class ExamInternalController {
    private final InternalService internal;
    private final PaperService papers;
    private final SubmissionService submissions;

    public ExamInternalController(InternalService internal, PaperService papers, SubmissionService submissions) {
        this.internal = internal;
        this.papers = papers;
        this.submissions = submissions;
    }

    @GetMapping("/exams/{id}")
    public InternalExam exam(@PathVariable UUID id) {
        TenantContext.require();
        return internal.exam(id);
    }

    @GetMapping("/exams")
    public InternalExams exams(@RequestParam(required = false) UUID semesterId, @RequestParam(required = false) String mode,
                               @RequestParam(required = false) String status) {
        TenantContext.require();
        return internal.list(semesterId, mode, status);
    }

    @PostMapping("/papers")
    public PaperView paper(@RequestBody PaperIn in) {
        TenantContext.require();
        return papers.candidatePaper(in.examId(), in.studentId(), in.variant(), in.attemptId());
    }

    @PostMapping("/submissions")
    public SubmissionResult submit(@RequestBody SubmissionIn in) {
        TenantContext.require();
        return submissions.submit(in);
    }

    @PostMapping("/absences")
    public AbsencesResult absences(@RequestBody AbsencesIn in) {
        TenantContext.require();
        return submissions.absences(in);
    }

    @GetMapping("/results")
    public InternalResults results(@RequestParam UUID courseId, @RequestParam UUID semesterId) {
        TenantContext.require();
        return internal.forCourse(courseId, semesterId);
    }

    @GetMapping("/students/{studentId}/results")
    public InternalResults studentResults(@PathVariable UUID studentId, @RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return internal.forStudent(studentId, semesterId);
    }
}
