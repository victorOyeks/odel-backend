package com.odel.results.controller;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.StudentDtos.Verify;
import com.odel.results.service.StudentResultsService;
import com.odel.results.service.TranscriptService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Anyone (an employer, another university) checks a statement of result or a transcript (B10) by its verification code, on the
 * university's host. No session. The receiver of an emailed official transcript opens the signed PDF by its code.
 */
@RestController
@RequestMapping("/api/v1/public/results")
public class PublicResultsController {
    private final StudentResultsService results;
    private final TranscriptService transcripts;

    public PublicResultsController(StudentResultsService results, TranscriptService transcripts) {
        this.results = results;
        this.transcripts = transcripts;
    }

    @GetMapping("/verify/{code}")
    public Verify verify(@PathVariable String code) {
        requireUniversity();
        if (isTranscriptCode(code)) {
            return transcripts.verify(code);
        }
        return results.verify(code);
    }

    @GetMapping("/verify/{code}/transcript.pdf")
    public ResponseEntity<byte[]> transcript(@PathVariable String code) {
        requireUniversity();
        if (!isTranscriptCode(code)) {
            throw ApiException.notFound();
        }
        return TranscriptController.pdf(transcripts.receiverPdf(code), "transcript.pdf");
    }

    static boolean isTranscriptCode(String code) {
        return code != null && code.trim().toUpperCase(Locale.ROOT).startsWith("TRN-");
    }

    static void requireUniversity() {
        if (TenantContext.current().equals(TenantContext.NONE) || TenantContext.current().equals(TenantContext.PLATFORM_TENANT_ID)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "no_university", "Open the check on the university's own address.");
        }
    }
}
