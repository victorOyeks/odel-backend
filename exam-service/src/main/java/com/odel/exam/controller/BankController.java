package com.odel.exam.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.exam.dto.BankDtos.*;
import com.odel.exam.service.BankService;
import com.odel.exam.service.QuestionImportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Question banks, questions, review and import (docs/api-b5-exam.md 1–3). */
@RestController
@RequestMapping("/api/v1/exam/banks")
public class BankController {
    private final BankService banks;
    private final QuestionImportService imports;

    public BankController(BankService banks, QuestionImportService imports) {
        this.banks = banks;
        this.imports = imports;
    }

    @GetMapping
    public BankList list(CurrentUserArg.Holder cu) {
        return banks.list(cu.user());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BankView create(CurrentUserArg.Holder cu, @RequestBody BankIn in) {
        return banks.create(cu.user(), in);
    }

    @GetMapping("/template.csv")
    public ResponseEntity<String> template() {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"question-template.csv\"").body(QuestionImportService.template());
    }

    @GetMapping("/{id}")
    public BankView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return banks.get(cu.user(), id);
    }

    @PutMapping("/{id}/settings")
    public BankView settings(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SettingsIn in) {
        return banks.settings(cu.user(), id, in);
    }

    @PostMapping("/{id}/lock")
    public BankView lock(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) LockIn in) {
        return banks.lock(cu.user(), id, in);
    }

    @PostMapping("/{id}/unlock")
    public BankView unlock(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UnlockIn in) {
        return banks.unlock(cu.user(), id, in);
    }

    // ---- questions

    @GetMapping("/{id}/questions")
    public QuestionPage questions(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String status,
                                  @RequestParam(required = false) UUID topicId, @RequestParam(required = false) String type,
                                  @RequestParam(required = false) String difficulty, @RequestParam(required = false) String q,
                                  @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "50") int size) {
        return banks.questions(cu.user(), id, status, topicId, type, difficulty, q, mine, page, size);
    }

    @PostMapping("/{id}/questions")
    @ResponseStatus(HttpStatus.CREATED)
    public QuestionView add(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody QuestionIn in) {
        return banks.create(cu.user(), id, in);
    }

    @PostMapping("/{id}/questions/approve")
    public BulkApproveResult approveMany(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody BulkApproveIn in) {
        return banks.approveMany(cu.user(), id, in);
    }

    @GetMapping("/{id}/questions/{qid}")
    public QuestionView question(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID qid) {
        return banks.question(cu.user(), id, qid);
    }

    @PutMapping("/{id}/questions/{qid}")
    public QuestionView update(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID qid, @RequestBody QuestionIn in) {
        return banks.update(cu.user(), id, qid, in);
    }

    @DeleteMapping("/{id}/questions/{qid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID qid) {
        banks.delete(cu.user(), id, qid);
    }

    @PostMapping("/{id}/questions/{qid}/approve")
    public ReviewResult approve(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID qid) {
        return banks.approve(cu.user(), id, qid);
    }

    @PostMapping("/{id}/questions/{qid}/return")
    public ReviewResult giveBack(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID qid, @RequestBody ReturnIn in) {
        return banks.giveBack(cu.user(), id, qid, in);
    }

    // ---- import

    @PostMapping("/{id}/imports/upload-link")
    public UploadLink uploadLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadIn in) {
        return imports.uploadLink(cu.user(), id, in);
    }

    @PostMapping("/{id}/imports")
    @ResponseStatus(HttpStatus.CREATED)
    public ImportView check(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ImportIn in) {
        return imports.check(cu.user(), id, in);
    }

    @GetMapping("/{id}/imports/{importId}")
    public ImportView getImport(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID importId, @RequestParam(required = false) String status) {
        return imports.get(cu.user(), id, importId, status);
    }

    @PutMapping("/{id}/imports/{importId}/rows/{row}")
    public ImportView fixRow(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID importId, @PathVariable int row, @RequestBody RowIn in) {
        return imports.fixRow(cu.user(), id, importId, row, in);
    }

    @PostMapping("/{id}/imports/{importId}/rows/{row}/skip")
    public ImportView skipRow(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID importId, @PathVariable int row) {
        return imports.skipRow(cu.user(), id, importId, row);
    }

    @PostMapping("/{id}/imports/{importId}/confirm")
    public ImportView confirm(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID importId) {
        return imports.confirm(cu.user(), id, importId);
    }
}
