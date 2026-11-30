package com.odel.assessment.controller;

import com.odel.assessment.dto.AssessmentDtos.*;
import com.odel.assessment.dto.BankDtos.QuestionIn;
import com.odel.assessment.dto.BankDtos.QuestionView;
import com.odel.assessment.dto.GradebookDtos.Gradebook;
import com.odel.assessment.dto.GradebookDtos.SendResult;
import com.odel.assessment.dto.MarkingDtos.OnHoldList;
import com.odel.assessment.service.*;
import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** A course's assessments (AB-01), question bank (AB-03b … i), new quizzes and assignments, weights (AB-06), gradebook (MK-06, MK-07), on hold (MK-03b). */
@RestController
@RequestMapping("/api/v1/assessments/courses")
public class CourseController {
    private final AssessmentService assessments;
    private final QuestionBankService bank;
    private final GradebookService gradebook;
    private final MarkingService marking;

    public CourseController(AssessmentService assessments, QuestionBankService bank, GradebookService gradebook, MarkingService marking) {
        this.assessments = assessments;
        this.bank = bank;
        this.gradebook = gradebook;
        this.marking = marking;
    }

    @GetMapping
    public CourseList courses(CurrentUserArg.Holder cu) {
        return assessments.courses(cu.user());
    }

    @GetMapping("/{courseId}")
    public CourseView course(CurrentUserArg.Holder cu, @PathVariable UUID courseId) {
        return assessments.course(cu.user(), courseId);
    }

    @GetMapping("/{courseId}/questions")
    public PageResponse<QuestionView> bank(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestParam(required = false) String q,
                                           @RequestParam(required = false) String type, @RequestParam(required = false) String topic,
                                           @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return bank.bank(cu.user(), courseId, q, type, topic, page, size);
    }

    @PostMapping("/{courseId}/questions")
    @ResponseStatus(HttpStatus.CREATED)
    public QuestionView addQuestion(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestBody QuestionIn in) {
        return bank.create(cu.user(), courseId, in);
    }

    @PostMapping("/{courseId}/quizzes")
    @ResponseStatus(HttpStatus.CREATED)
    public AssessmentView newQuiz(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestBody AssessmentIn in) {
        return assessments.createQuiz(cu.user(), courseId, in);
    }

    @PostMapping("/{courseId}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public AssessmentView newAssignment(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestBody AssessmentIn in) {
        return assessments.createAssignment(cu.user(), courseId, in);
    }

    @PutMapping("/{courseId}/weights")
    public CourseView weights(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestBody WeightsIn in) {
        return gradebook.setWeights(cu.user(), courseId, in);
    }

    @GetMapping("/{courseId}/gradebook")
    public Gradebook gradebook(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestParam(required = false) String q,
                               @RequestParam(required = false) UUID centreId, @RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "25") int size) {
        return gradebook.gradebook(cu.user(), courseId, q, centreId, page, size);
    }

    @GetMapping("/{courseId}/gradebook.xlsx")
    public ResponseEntity<byte[]> gradebookExcel(CurrentUserArg.Holder cu, @PathVariable UUID courseId) {
        byte[] file = gradebook.excel(cu.user(), courseId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"gradebook.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file);
    }

    @PostMapping("/{courseId}/gradebook/send")
    public SendResult send(CurrentUserArg.Holder cu, @PathVariable UUID courseId) {
        return gradebook.send(cu.user(), courseId);
    }

    @GetMapping("/{courseId}/on-hold")
    public OnHoldList onHold(CurrentUserArg.Holder cu, @PathVariable UUID courseId) {
        return marking.onHold(cu.user(), courseId);
    }
}
