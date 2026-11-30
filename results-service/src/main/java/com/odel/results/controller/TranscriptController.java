package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.TranscriptDtos.Detail;
import com.odel.results.dto.TranscriptDtos.HoldIn;
import com.odel.results.dto.TranscriptDtos.Page;
import com.odel.results.dto.TranscriptDtos.RejectIn;
import com.odel.results.dto.TranscriptDtos.Request;
import com.odel.results.dto.TranscriptDtos.RequestIn;
import com.odel.results.dto.TranscriptDtos.Requests;
import com.odel.results.service.TranscriptService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Transcripts (B10): the student's requests (TR-00 … TR-03) and the Registry's list and check (RX-01, RX-02). */
@RestController
@RequestMapping("/api/v1/results")
public class TranscriptController {
    private final TranscriptService transcripts;

    public TranscriptController(TranscriptService transcripts) {
        this.transcripts = transcripts;
    }

    static ResponseEntity<byte[]> pdf(byte[] body, String fileName) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(body);
    }

    // ---- the student

    @GetMapping("/me/transcripts")
    public Requests mine(CurrentUserArg.Holder cu) {
        return transcripts.mine(cu.user());
    }

    @PostMapping("/me/transcripts")
    @ResponseStatus(HttpStatus.CREATED)
    public Request request(CurrentUserArg.Holder cu, @RequestBody(required = false) RequestIn in) {
        return transcripts.request(cu.user(), in);
    }

    @GetMapping("/me/transcripts/{id}")
    public Request one(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return transcripts.one(cu.user(), id);
    }

    @GetMapping("/me/transcripts/{id}/transcript.pdf")
    public ResponseEntity<byte[]> myCopy(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        byte[] body = transcripts.myCopy(cu.user(), id);
        return pdf(body, transcripts.fileName(id).replace(".pdf", "-copy.pdf"));
    }

    // ---- the Registry

    @GetMapping("/transcripts")
    public Page list(CurrentUserArg.Holder cu, @RequestParam(required = false) String status, @RequestParam(required = false) String q,
                     @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return transcripts.list(cu.user(), status, q, page, size);
    }

    @GetMapping("/transcripts/{id}")
    public Detail detail(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return transcripts.detail(cu.user(), id);
    }

    @PostMapping("/transcripts/{id}/sign")
    public Detail sign(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return transcripts.sign(cu.user(), id);
    }

    @PostMapping("/transcripts/{id}/hold")
    public Detail hold(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) HoldIn in) {
        return transcripts.hold(cu.user(), id, in);
    }

    @PostMapping("/transcripts/{id}/release")
    public Detail release(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return transcripts.release(cu.user(), id);
    }

    @PostMapping("/transcripts/{id}/reject")
    public Detail reject(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) RejectIn in) {
        return transcripts.reject(cu.user(), id, in);
    }

    @GetMapping("/transcripts/{id}/transcript.pdf")
    public ResponseEntity<byte[]> registryPdf(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        byte[] body = transcripts.registryPdf(cu.user(), id);
        return pdf(body, transcripts.fileName(id));
    }
}
