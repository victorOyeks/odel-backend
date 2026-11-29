package com.odel.results.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.ChangeDtos.ChangeIn;
import com.odel.results.dto.ChangeDtos.ChangeView;
import com.odel.results.dto.SheetDtos.*;
import com.odel.results.service.ChangeService;
import com.odel.results.service.SheetService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** RS-01 … RS-07: the lecturer's score sheets, coursework, missing scores, submit, and asking for a change. */
@RestController
@RequestMapping("/api/v1/results/sheets")
public class SheetController {
    private final SheetService sheets;
    private final ChangeService changes;

    public SheetController(SheetService sheets, ChangeService changes) {
        this.sheets = sheets;
        this.changes = changes;
    }

    @GetMapping
    public SheetList list(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam(required = false) String status) {
        return sheets.list(cu.user(), semesterId, status);
    }

    @GetMapping("/{id}")
    public SheetView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return sheets.get(cu.user(), id);
    }

    @PutMapping("/{id}/rows/{studentId}")
    public RowView row(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID studentId, @RequestBody JsonNode body) {
        return sheets.setRow(cu.user(), id, studentId, body);
    }

    @PutMapping("/{id}/ca-source")
    public SheetView caSource(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CaSourceIn in) {
        return sheets.caSource(cu.user(), id, in);
    }

    @PostMapping("/{id}/ca/upload-link")
    public UploadLink caLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadLinkIn in) {
        return sheets.caUploadLink(cu.user(), id, in);
    }

    @GetMapping(value = "/{id}/ca/template.csv", produces = "text/csv")
    public ResponseEntity<String> caTemplate(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"coursework.csv\"")
                .contentType(MediaType.parseMediaType("text/csv")).body(sheets.caTemplate(cu.user(), id));
    }

    @PostMapping("/{id}/ca/check")
    public ResponseEntity<CaCheck> caCheck(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody FileIn in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sheets.caCheck(cu.user(), id, in));
    }

    @PostMapping("/{id}/ca/uploads/{uploadId}/confirm")
    public SheetView caConfirm(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID uploadId) {
        return sheets.caConfirm(cu.user(), id, uploadId);
    }

    @PostMapping("/{id}/submit")
    public SheetView submit(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) SubmitIn in) {
        return sheets.submit(cu.user(), id, in);
    }

    @PostMapping("/{id}/changes")
    public ResponseEntity<ChangeView> change(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ChangeIn in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(changes.create(cu.user(), id, in));
    }
}
