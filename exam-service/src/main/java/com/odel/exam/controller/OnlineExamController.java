package com.odel.exam.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.exam.dto.ProctorDtos.AnswersIn;
import com.odel.exam.dto.ProctorDtos.CheckIn;
import com.odel.exam.dto.ProctorDtos.ConsentIn;
import com.odel.exam.dto.ProctorDtos.EventIn;
import com.odel.exam.dto.ProctorDtos.MyExam;
import com.odel.exam.dto.ProctorDtos.MyExams;
import com.odel.exam.dto.ProctorDtos.MySitting;
import com.odel.exam.dto.ProctorDtos.Saved;
import com.odel.exam.dto.ProctorDtos.SnapshotIn;
import com.odel.exam.dto.ProctorDtos.SnapshotLink;
import com.odel.exam.dto.ProctorDtos.SnapshotLinkIn;
import com.odel.exam.dto.ProctorDtos.StartIn;
import com.odel.exam.dto.ProctorDtos.Started;
import com.odel.exam.dto.ProctorDtos.Warning;
import com.odel.exam.service.OnlineExamService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The student's online proctored exam (B10 PX-01 … PX-07; docs/api-b10-operations.md §1). */
@RestController
@RequestMapping("/api/v1/exam/online")
public class OnlineExamController {
    private final OnlineExamService online;

    public OnlineExamController(OnlineExamService online) {
        this.online = online;
    }

    @GetMapping("/exams")
    public MyExams exams(CurrentUserArg.Holder cu) {
        return online.myExams(cu.user());
    }

    @GetMapping("/exams/{examId}")
    public MyExam exam(CurrentUserArg.Holder cu, @PathVariable UUID examId) {
        return online.exam(cu.user(), examId);
    }

    @PostMapping("/exams/{examId}/check")
    public MyExam check(CurrentUserArg.Holder cu, @PathVariable UUID examId, @RequestBody(required = false) CheckIn in) {
        return online.check(cu.user(), examId, in);
    }

    @PostMapping("/exams/{examId}/consent")
    public MyExam consent(CurrentUserArg.Holder cu, @PathVariable UUID examId, @RequestBody(required = false) ConsentIn in) {
        return online.consent(cu.user(), examId, in);
    }

    @PostMapping("/exams/{examId}/start")
    public Started start(CurrentUserArg.Holder cu, @PathVariable UUID examId, @RequestBody(required = false) StartIn in) {
        return online.start(cu.user(), examId, in);
    }

    @GetMapping("/sittings/{id}")
    public MySitting sitting(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return online.sitting(cu.user(), id);
    }

    @PutMapping("/sittings/{id}/answers")
    public Saved answers(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) AnswersIn in) {
        return online.saveAnswers(cu.user(), id, in);
    }

    @PostMapping("/sittings/{id}/snapshots/upload-link")
    public SnapshotLink snapshotLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) SnapshotLinkIn in) {
        return online.snapshotLink(cu.user(), id, in);
    }

    @PostMapping("/sittings/{id}/snapshots")
    public MySitting snapshot(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) SnapshotIn in) {
        return online.snapshot(cu.user(), id, in);
    }

    @PostMapping("/sittings/{id}/events")
    public Warning event(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) EventIn in) {
        return online.event(cu.user(), id, in);
    }

    @PostMapping("/sittings/{id}/submit")
    public MySitting submit(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) AnswersIn in) {
        return online.submit(cu.user(), id, in);
    }
}
