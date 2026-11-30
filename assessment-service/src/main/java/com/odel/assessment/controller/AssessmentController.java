package com.odel.assessment.controller;

import com.odel.assessment.dto.AssessmentDtos.*;
import com.odel.assessment.dto.MarkingDtos.*;
import com.odel.assessment.dto.QuizDtos.*;
import com.odel.assessment.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * One quiz or assignment for staff: settings, questions, brief, publish, close, delete, duplicate (AB-01d … AB-05b); quiz results and
 * short answers (AB-07, MK-05); groups, submissions, release and extensions of an assignment (MK-01, MK-04, MK-08).
 */
@RestController
@RequestMapping("/api/v1/assessments/{id:[0-9a-fA-F\\-]{36}}")
public class AssessmentController {
    private final AssessmentService assessments;
    private final QuizResultsService quizResults;
    private final MarkingService marking;
    private final ExtensionService extensions;

    public AssessmentController(AssessmentService assessments, QuizResultsService quizResults, MarkingService marking, ExtensionService extensions) {
        this.assessments = assessments;
        this.quizResults = quizResults;
        this.marking = marking;
        this.extensions = extensions;
    }

    @GetMapping
    public AssessmentView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return assessments.get(cu.user(), id);
    }

    @PutMapping
    public AssessmentView update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AssessmentIn in) {
        return assessments.update(cu.user(), id, in);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        assessments.delete(cu.user(), id);
    }

    @PutMapping("/questions")
    public AssessmentView questions(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody QuestionIds in) {
        return assessments.setQuestions(cu.user(), id, in);
    }

    @PostMapping("/brief/upload-link")
    public UploadLink briefLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody FileIn in) {
        return assessments.briefUploadLink(cu.user(), id, in);
    }

    @PutMapping("/brief")
    public AssessmentView brief(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody FileIn in) {
        return assessments.setBrief(cu.user(), id, in);
    }

    @PostMapping("/publish")
    public AssessmentView publish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return assessments.publish(cu.user(), id);
    }

    @PostMapping("/close")
    public AssessmentView close(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return assessments.close(cu.user(), id);
    }

    @PostMapping("/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public AssessmentView duplicate(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return assessments.duplicate(cu.user(), id);
    }

    // ---- quizzes
    @GetMapping("/attempts")
    public AttemptPage attempts(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String q,
                                @RequestParam(required = false) UUID centreId, @RequestParam(required = false) String status,
                                @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return quizResults.byStudent(cu.user(), id, q, centreId, status, page, size);
    }

    @GetMapping("/questions/stats")
    public QuestionStats stats(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return quizResults.byQuestion(cu.user(), id);
    }

    @PostMapping("/extra-attempts")
    @ResponseStatus(HttpStatus.CREATED)
    public ExtraAttemptView extraAttempt(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ExtraAttemptIn in) {
        return quizResults.giveAttempt(cu.user(), id, in);
    }

    @GetMapping("/short-answers")
    public ShortAnswerPage shortAnswers(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) UUID questionId,
                                        @RequestParam(required = false) String marked, @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "25") int size) {
        return quizResults.shortAnswers(cu.user(), id, questionId, marked, page, size);
    }

    @PostMapping("/short-answers/complete")
    public MarkingDone shortAnswersDone(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return quizResults.completeShortAnswers(cu.user(), id);
    }

    // ---- assignments
    @GetMapping("/groups")
    public GroupList groups(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.groups(cu.user(), id);
    }

    @GetMapping("/submissions")
    public SubmissionPage submissions(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String filter,
                                      @RequestParam(required = false) UUID centreId, @RequestParam(required = false) String q,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return marking.list(cu.user(), id, filter, centreId, q, page, size);
    }

    @PostMapping("/release")
    public ReleaseResult release(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ReleaseIn in) {
        return marking.release(cu.user(), id, in);
    }

    @GetMapping("/extensions")
    public ExtensionList extensions(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return extensions.list(cu.user(), id);
    }

    @PostMapping("/extensions")
    @ResponseStatus(HttpStatus.CREATED)
    public ExtensionView grant(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody GrantIn in) {
        return extensions.grant(cu.user(), id, in);
    }
}
