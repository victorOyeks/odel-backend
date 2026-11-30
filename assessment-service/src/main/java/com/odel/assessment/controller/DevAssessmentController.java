package com.odel.assessment.controller;

import com.odel.assessment.config.AssessmentProperties;
import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Attempt;
import com.odel.assessment.repository.AssessmentRepository;
import com.odel.assessment.repository.AttemptRepository;
import com.odel.assessment.service.AssessmentJobs;
import com.odel.assessment.service.CourseAccess;
import com.odel.common.ApiException;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Dev profile only: move an assessment's times or an attempt's clock by some minutes (the server's clock stays real), and run the
 * timer and originality jobs now, so a journey can make a quiz run out or an assignment pass its due date.
 */
@RestController
@RequestMapping("/api/v1/dev/assessments")
public class DevAssessmentController {
    private final AssessmentProperties props;
    private final AssessmentRepository assessments;
    private final AttemptRepository attempts;
    private final AssessmentJobs jobs;
    private final CourseAccess access;

    public DevAssessmentController(AssessmentProperties props, AssessmentRepository assessments, AttemptRepository attempts, AssessmentJobs jobs,
                                   CourseAccess access) {
        this.props = props;
        this.assessments = assessments;
        this.attempts = attempts;
        this.jobs = jobs;
        this.access = access;
    }

    public record ShiftIn(Integer minutes) {}

    /** The course's lecturer moves an assessment's open, close and late times. */
    @PostMapping("/{id}/shift")
    public Map<String, Object> shiftAssessment(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ShiftIn in) {
        requireDev();
        Assessment assessment = assessments.findInTenant(id).orElseThrow(ApiException::notFound);
        CourseAccess.requireLecturer(access.seat(cu.user(), assessment.getCourseId()));
        Duration shift = Duration.ofMinutes(minutes(in));
        assessment.setOpensAt(assessment.getOpensAt().plus(shift));
        assessment.setClosesAt(assessment.getClosesAt().plus(shift));
        if (assessment.getLateClosesAt() != null) {
            assessment.setLateClosesAt(assessment.getLateClosesAt().plus(shift));
        }
        assessments.saveAndFlush(assessment);
        return Map.of("id", id, "opensAt", assessment.getOpensAt(), "closesAt", assessment.getClosesAt());
    }

    /** The student moves her own attempt's start and end (to make time run out). */
    @PostMapping("/attempts/{attemptId}/shift")
    public Map<String, Object> shiftAttempt(CurrentUserArg.Holder cu, @PathVariable UUID attemptId, @RequestBody ShiftIn in) {
        requireDev();
        Attempt attempt = attempts.findInTenant(attemptId).orElseThrow(ApiException::notFound);
        if (!attempt.getUserId().equals(cu.user().userId())) {
            throw ApiException.notFound();
        }
        Duration shift = Duration.ofMinutes(minutes(in));
        attempt.setStartedAt(attempt.getStartedAt().plus(shift));
        attempt.setEndsAt(attempt.getEndsAt().plus(shift));
        attempts.saveAndFlush(attempt);
        return Map.of("id", attemptId, "endsAt", attempt.getEndsAt());
    }

    @PostMapping("/jobs/run")
    public AssessmentJobs.Ran runJobs(CurrentUserArg.Holder cu) {
        requireDev();
        return jobs.runNow();
    }

    private void requireDev() {
        if (!props.devEndpoints()) {
            throw ApiException.notFound();
        }
    }

    private static int minutes(ShiftIn in) {
        int minutes = in == null || in.minutes() == null ? 0 : in.minutes();
        if (Math.abs(minutes) > 60 * 24 * 60) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", "Shift by at most 60 days.");
        }
        return minutes;
    }
}
