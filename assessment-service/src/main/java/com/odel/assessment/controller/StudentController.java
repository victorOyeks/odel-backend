package com.odel.assessment.controller;

import com.odel.assessment.dto.AssessmentDtos.UploadLink;
import com.odel.assessment.dto.QuizDtos.*;
import com.odel.assessment.dto.StudentDtos.*;
import com.odel.assessment.service.AttemptService;
import com.odel.assessment.service.StudentWorkService;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** The student (AS-00 … AS-18b): her list, one assessment, the quiz player, uploads, more time and her coursework. Her own work only. */
@RestController
@RequestMapping("/api/v1/assessments/me")
public class StudentController {
    private final StudentWorkService work;
    private final AttemptService attempts;

    public StudentController(StudentWorkService work, AttemptService attempts) {
        this.work = work;
        this.attempts = attempts;
    }

    @GetMapping
    public MyList list(CurrentUserArg.Holder cu, @RequestParam(required = false) String filter) {
        return work.list(cu.user(), filter);
    }

    @GetMapping("/coursework")
    public Coursework coursework(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID courseId) {
        return work.coursework(cu.user(), courseId);
    }

    @GetMapping("/{id:[0-9a-fA-F\\-]{36}}")
    public MyAssessment detail(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return work.detail(cu.user(), id);
    }

    /** 201 for a new attempt, 200 when the one in progress is resumed. */
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/attempts")
    public ResponseEntity<AttemptStarted> start(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        AttemptStarted started = attempts.start(cu.user(), id);
        HttpStatus status = started.resumed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(started);
    }

    @GetMapping("/attempts/{attemptId}")
    public AttemptResult attempt(CurrentUserArg.Holder cu, @PathVariable UUID attemptId) {
        return attempts.view(cu.user(), attemptId);
    }

    @PutMapping("/attempts/{attemptId}/answers/{questionId}")
    public Saved save(CurrentUserArg.Holder cu, @PathVariable UUID attemptId, @PathVariable UUID questionId, @RequestBody AnswerIn in) {
        return attempts.save(cu.user(), attemptId, questionId, in);
    }

    @PostMapping("/attempts/{attemptId}/submit")
    public AttemptResult submit(CurrentUserArg.Holder cu, @PathVariable UUID attemptId, @RequestBody(required = false) TokenIn in) {
        return attempts.submitByStudent(cu.user(), attemptId, in);
    }

    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/upload-link")
    public UploadLink uploadLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadIn in) {
        return work.uploadLink(cu.user(), id, in);
    }

    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/submission")
    @ResponseStatus(HttpStatus.CREATED)
    public Receipt submitWork(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SubmitIn in) {
        return work.submit(cu.user(), id, in);
    }

    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/extension-request")
    @ResponseStatus(HttpStatus.CREATED)
    public MyExtension askForMoreTime(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ExtensionRequestIn in) {
        return work.requestExtension(cu.user(), id, in);
    }
}
