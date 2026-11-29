package com.odel.live.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.service.StudentLiveService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/** The student's classes, Join, recordings and Home summary (docs/api-b4-live.md 4). */
@RestController
@RequestMapping("/api/v1/live/me")
public class StudentLiveController {
    private final StudentLiveService students;

    public StudentLiveController(StudentLiveService students) {
        this.students = students;
    }

    @GetMapping("/classes")
    public Week week(CurrentUserArg.Holder cu, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                     @RequestParam(required = false) UUID courseId) {
        return students.week(cu.user(), from, to, courseId);
    }

    @GetMapping("/classes/{id}")
    public StudentClass get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return students.get(cu.user(), id);
    }

    @PostMapping("/classes/{id}/join")
    public JoinOut join(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return students.join(cu.user(), id);
    }

    @GetMapping("/recordings")
    public Recordings recordings(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID courseId) {
        return students.recordings(cu.user(), courseId);
    }

    @GetMapping("/summary")
    public Summary summary(CurrentUserArg.Holder cu) {
        return students.summary(cu.user());
    }
}
