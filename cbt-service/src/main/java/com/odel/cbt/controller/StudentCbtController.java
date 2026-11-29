package com.odel.cbt.controller;

import com.odel.cbt.service.Access;
import com.odel.cbt.service.StudentExams;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** The student's exam timetable and slip (X-01 … X-03, E-22). */
@RestController
@RequestMapping("/api/v1/cbt/me")
public class StudentCbtController {
    private final StudentExams exams;
    private final Access access;

    public StudentCbtController(StudentExams exams, Access access) {
        this.exams = exams;
        this.access = access;
    }

    @GetMapping("/timetable")
    public Map<String, Object> timetable(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return exams.timetable(access.student(cu.user()), semesterId);
    }

    @GetMapping("/slip")
    public Map<String, Object> slip(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return exams.slip(access.student(cu.user()), semesterId);
    }

    @GetMapping("/slip.pdf")
    public ResponseEntity<byte[]> slipPdf(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"exam-slip.pdf\"").body(exams.slipPdf(access.student(cu.user()), semesterId));
    }
}
