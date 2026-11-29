package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.StudentDtos.*;
import com.odel.results.service.StudentResultsService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** G-01 … G-04b: the student's own published results, history, progress and statement. */
@RestController
@RequestMapping("/api/v1/results/me")
public class StudentResultsController {
    private final StudentResultsService results;

    public StudentResultsController(StudentResultsService results) {
        this.results = results;
    }

    @GetMapping
    public Me me(CurrentUserArg.Holder cu) {
        return results.me(cu.user());
    }

    @GetMapping("/semesters/{semesterId}")
    public SemesterResults semester(CurrentUserArg.Holder cu, @PathVariable UUID semesterId) {
        return results.semester(cu.user(), semesterId);
    }

    @GetMapping("/history")
    public History history(CurrentUserArg.Holder cu) {
        return results.history(cu.user());
    }

    @GetMapping("/progress")
    public Progress progress(CurrentUserArg.Holder cu) {
        return results.progress(cu.user());
    }

    @GetMapping(value = "/semesters/{semesterId}/statement.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> statement(CurrentUserArg.Holder cu, @PathVariable UUID semesterId) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"statement-of-result.pdf\"")
                .contentType(MediaType.APPLICATION_PDF).body(results.statementPdf(cu.user(), semesterId));
    }
}
