package com.odel.exam.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.exam.dto.BankDtos.UploadIn;
import com.odel.exam.dto.BankDtos.UploadLink;
import com.odel.exam.dto.ExamDtos.*;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.service.ExamSetupService;
import com.odel.exam.service.MarkingService;
import com.odel.exam.service.ScoreService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Exams, papers, marking, results and paper scores (docs/api-b5-exam.md 4–6). */
@RestController
@RequestMapping("/api/v1/exam")
public class ExamController {
    private final ExamSetupService setup;
    private final MarkingService marking;
    private final ScoreService scores;

    public ExamController(ExamSetupService setup, MarkingService marking, ScoreService scores) {
        this.setup = setup;
        this.marking = marking;
        this.scores = scores;
    }

    static ResponseEntity<String> csv(String name, String body) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"").body(body);
    }

    @GetMapping("/exams")
    public ExamList list(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return setup.list(cu.user(), semesterId);
    }

    @PostMapping("/exams")
    @ResponseStatus(HttpStatus.CREATED)
    public ExamView create(CurrentUserArg.Holder cu, @RequestBody ExamIn in) {
        return setup.create(cu.user(), in);
    }

    @GetMapping("/exams/{id}")
    public ExamView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return setup.get(cu.user(), id);
    }

    @PutMapping("/exams/{id}")
    public ExamView update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SetupIn in) {
        return setup.update(cu.user(), id, in);
    }

    @DeleteMapping("/exams/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        setup.delete(cu.user(), id);
    }

    @GetMapping("/exams/{id}/preview")
    public PaperView preview(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(defaultValue = "1") int sample) {
        return setup.preview(cu.user(), id, sample);
    }

    @PostMapping("/exams/{id}/publish")
    public ExamView publish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return setup.publish(cu.user(), id);
    }

    @PostMapping("/exams/{id}/unpublish")
    public ExamView unpublish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return setup.unpublish(cu.user(), id);
    }

    @PostMapping("/exams/{id}/question-paper/upload-link")
    public UploadLink paperUploadLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadIn in) {
        return setup.paperUploadLink(cu.user(), id, in);
    }

    @PutMapping("/exams/{id}/question-paper")
    public ExamView setPaper(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody FileIn in) {
        return setup.setPaper(cu.user(), id, in);
    }

    @GetMapping("/exams/{id}/question-paper")
    public FileLink paper(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return setup.paperLink(cu.user(), id);
    }

    // ---- marking

    @GetMapping("/marking")
    public Progress progress(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return marking.progress(cu.user(), semesterId);
    }

    @GetMapping("/exams/{id}/marking")
    public ExamMarking marking(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.marking(cu.user(), id);
    }

    @GetMapping("/exams/{id}/marking/questions/{questionId}/next")
    public NextScript next(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID questionId, @RequestParam(required = false) UUID after) {
        return marking.next(cu.user(), id, questionId, after);
    }

    @GetMapping("/exams/{id}/marking/questions/{questionId}/scripts/{submissionId}")
    public Script script(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID questionId, @PathVariable UUID submissionId) {
        return marking.script(cu.user(), id, questionId, submissionId);
    }

    @PutMapping("/exams/{id}/marking/questions/{questionId}/scripts/{submissionId}")
    public Marked mark(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID questionId, @PathVariable UUID submissionId, @RequestBody MarkIn in) {
        return marking.mark(cu.user(), id, questionId, submissionId, in);
    }

    @PostMapping("/exams/{id}/marking/complete")
    public ExamView complete(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.complete(cu.user(), id);
    }

    @PostMapping("/exams/{id}/remind")
    public Reminded remind(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return marking.remind(cu.user(), id);
    }

    @GetMapping("/exams/{id}/results")
    public ResultList results(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String q,
                              @RequestParam(required = false) String status) {
        return marking.results(cu.user(), id, q, status);
    }

    @GetMapping("/exams/{id}/results.csv")
    public ResponseEntity<String> resultsCsv(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return csv("results.csv", marking.resultsCsv(cu.user(), id));
    }

    // ---- paper scores

    @GetMapping("/exams/{id}/score-sheet.csv")
    public ResponseEntity<String> sheet(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return csv("score-sheet.csv", scores.sheet(cu.user(), id));
    }

    @PostMapping("/exams/{id}/scores/upload-link")
    public UploadLink scoresUploadLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadIn in) {
        return scores.uploadLink(cu.user(), id, in);
    }

    @PostMapping("/exams/{id}/scores/check")
    @ResponseStatus(HttpStatus.CREATED)
    public BatchView check(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ScoresIn in) {
        return scores.check(cu.user(), id, in);
    }

    @GetMapping("/exams/{id}/scores/batches/{batchId}")
    public BatchView batch(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID batchId, @RequestParam(required = false) String status) {
        return scores.get(cu.user(), id, batchId, status);
    }

    @PutMapping("/exams/{id}/scores/batches/{batchId}/rows/{row}")
    public BatchView fixRow(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID batchId, @PathVariable int row, @RequestBody ScoreRowIn in) {
        return scores.fixRow(cu.user(), id, batchId, row, in);
    }

    @PostMapping("/exams/{id}/scores/batches/{batchId}/rows/{row}/skip")
    public BatchView skipRow(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID batchId, @PathVariable int row) {
        return scores.skipRow(cu.user(), id, batchId, row);
    }

    @PutMapping("/exams/{id}/scores/batches/{batchId}/missing/{studentId}")
    public BatchView decide(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID batchId, @PathVariable UUID studentId,
                            @RequestBody MissingIn in) {
        return scores.decide(cu.user(), id, batchId, studentId, in);
    }

    @PostMapping("/exams/{id}/scores/batches/{batchId}/confirm")
    public ConfirmResult confirm(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID batchId) {
        return scores.confirm(cu.user(), id, batchId);
    }
}
