package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.MarkingDtos.InternalExam;
import com.odel.exam.dto.MarkingDtos.InternalExams;
import com.odel.exam.dto.MarkingDtos.InternalResult;
import com.odel.exam.dto.MarkingDtos.InternalResults;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.OnlineSitting;
import com.odel.exam.entity.Result;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.OnlineSittingRepository;
import com.odel.exam.repository.ResultRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What cbt-service and B6 read: exam definitions and results. An online proctored exam is not in the CBT list (it is sat from home, not
 * at a centre). A result whose online sitting waits for a review, or was referred to the panel, is sent as HELD with no score until it
 * is decided; a panel's zero is sent as a score of 0.
 */
@Service
public class InternalService {
    private final ExamRepository exams;
    private final ResultRepository results;
    private final OnlineSittingRepository sittings;

    public InternalService(ExamRepository exams, ResultRepository results, OnlineSittingRepository sittings) {
        this.exams = exams;
        this.results = results;
        this.sittings = sittings;
    }

    public static InternalExam view(Exam exam) {
        boolean cbt = exam.getMode() == Exam.Mode.CBT;
        int objective = 0;
        int theory = 0;
        int answerCount = 0;
        if (cbt) {
            for (Model.Rule rule : PaperService.rules(exam)) {
                objective += rule.total();
            }
            theory = PaperService.theoryIds(exam).size();
            answerCount = exam.getTheoryAnswerCount();
        }
        return new InternalExam(
                exam.getId(),
                exam.getCourseId(),
                exam.getCourseCode(),
                exam.getCourseTitle(),
                exam.getSemesterId(),
                exam.getSessionId(),
                exam.getMode().name(),
                exam.getStatus().name(),
                exam.getDurationMinutes(),
                exam.getTotalMarks(),
                objective,
                theory,
                answerCount,
                objective + theory,
                exam.getPaperVersion(),
                exam.getPublishedAt(),
                exam.getTitle(),
                exam.getPrintAt(),
                exam.isOnlineProctored());
    }

    public InternalExam exam(UUID id) {
        Exam exam = exams.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam."));
        return view(exam);
    }

    /** mode: CBT (at the centres, online exams left out), ONLINE (sat from home), PAPER, or none; status: one or more, comma-separated. */
    public InternalExams list(UUID semesterId, String mode, String status) {
        List<Exam> list = semesterId == null ? exams.findAll() : exams.forSemester(semesterId);
        String wantedMode = mode == null || mode.isBlank() ? null : mode.trim().toUpperCase(Locale.ROOT);
        Set<String> wantedStatuses = null;
        if (status != null && !status.isBlank()) {
            wantedStatuses = new HashSet<>(List.of(status.trim().toUpperCase(Locale.ROOT).split("\\s*,\\s*")));
        }
        List<Exam> kept = new ArrayList<>();
        for (Exam exam : list) {
            if (!modeMatches(exam, wantedMode)) {
                continue;
            }
            if (wantedStatuses != null && !wantedStatuses.contains(exam.getStatus().name())) {
                continue;
            }
            kept.add(exam);
        }
        kept.sort(Comparator.comparing(Exam::getCourseCode));
        List<InternalExam> items = new ArrayList<>();
        for (Exam exam : kept) {
            items.add(view(exam));
        }
        return new InternalExams(items);
    }

    static boolean modeMatches(Exam exam, String wantedMode) {
        if (wantedMode == null) {
            return true;
        }
        if (wantedMode.equals("ONLINE")) {
            return exam.isOnlineProctored();
        }
        if (wantedMode.equals("CBT")) {
            return exam.getMode() == Exam.Mode.CBT && !exam.isOnlineProctored();
        }
        return exam.getMode().name().equals(wantedMode);
    }

    static InternalResult view(Result result, OnlineSitting sitting) {
        String status = result.getStatus().name();
        Double score = result.getScore();
        if (sitting != null && sitting.holdsResult()) {
            status = "HELD";
            score = null;
        } else if (sitting != null && sitting.getOutcome() == OnlineSitting.Outcome.MARK_ZERO) {
            status = "SCORED";
            score = 0.0;
        }
        return new InternalResult(
                result.getExamId(),
                result.getCourseId(),
                result.getCourseCode(),
                result.getSemesterId(),
                result.getStudentId(),
                result.getMatricNumber(),
                status,
                score,
                result.getMaxScore(),
                result.getSource().name(),
                result.isFinalResult(),
                result.getUpdatedAt());
    }

    public InternalResults forCourse(UUID courseId, UUID semesterId) {
        if (courseId == null || semesterId == null) {
            throw ApiException.badRequest("invalid", "courseId and semesterId are required.");
        }
        return withReviews(results.forCourse(courseId, semesterId));
    }

    public InternalResults forStudent(UUID studentId, UUID semesterId) {
        List<Result> list = semesterId == null ? results.forStudent(studentId) : results.forStudent(studentId, semesterId);
        return withReviews(list);
    }

    /** The results with the online sittings under review (or decided by the panel) of their exams, read in one query. */
    private InternalResults withReviews(List<Result> list) {
        Set<UUID> examIds = new HashSet<>();
        for (Result result : list) {
            examIds.add(result.getExamId());
        }
        Map<String, OnlineSitting> reviewed = new HashMap<>();
        if (!examIds.isEmpty()) {
            for (OnlineSitting sitting : sittings.reviewed(examIds)) {
                reviewed.put(sitting.getExamId() + "|" + sitting.getStudentId(), sitting);
            }
        }
        List<InternalResult> items = new ArrayList<>();
        for (Result result : list) {
            OnlineSitting sitting = reviewed.get(result.getExamId() + "|" + result.getStudentId());
            items.add(view(result, sitting));
        }
        return new InternalResults(items);
    }
}
