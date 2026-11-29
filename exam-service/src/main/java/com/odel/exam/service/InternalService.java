package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.Result;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.ResultRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/** What cbt-service and B6 read: exam definitions and results. */
@Service
public class InternalService {
    private final ExamRepository exams;
    private final ResultRepository results;

    public InternalService(ExamRepository exams, ResultRepository results) {
        this.exams = exams;
        this.results = results;
    }

    public static InternalExam view(Exam e) {
        int objective = PaperService.rules(e).stream().mapToInt(Model.Rule::total).sum();
        int theory = PaperService.theoryIds(e).size();
        return new InternalExam(e.getId(), e.getCourseId(), e.getCourseCode(), e.getCourseTitle(), e.getSemesterId(), e.getSessionId(), e.getMode().name(),
                e.getStatus().name(), e.getDurationMinutes(), e.getTotalMarks(), e.getMode() == Exam.Mode.CBT ? objective : 0,
                e.getMode() == Exam.Mode.CBT ? theory : 0, e.getMode() == Exam.Mode.CBT ? e.getTheoryAnswerCount() : 0,
                e.getMode() == Exam.Mode.CBT ? objective + theory : 0, e.getPaperVersion(), e.getPublishedAt(), e.getTitle(), e.getPrintAt());
    }

    public InternalExam exam(UUID id) {
        return view(exams.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam.")));
    }

    public InternalExams list(UUID semesterId, String mode, String status) {
        List<Exam> list = semesterId == null ? exams.findAll() : exams.forSemester(semesterId);
        String m = mode == null || mode.isBlank() ? null : mode.trim().toUpperCase(Locale.ROOT);
        Set<String> st = status == null || status.isBlank() ? null : new HashSet<>(Arrays.asList(status.trim().toUpperCase(Locale.ROOT).split("\\s*,\\s*")));
        return new InternalExams(list.stream().filter(e -> m == null || e.getMode().name().equals(m)).filter(e -> st == null || st.contains(e.getStatus().name()))
                .sorted(Comparator.comparing(Exam::getCourseCode)).map(InternalService::view).toList());
    }

    static InternalResult view(Result r) {
        return new InternalResult(r.getExamId(), r.getCourseId(), r.getCourseCode(), r.getSemesterId(), r.getStudentId(), r.getMatricNumber(), r.getStatus().name(),
                r.getScore(), r.getMaxScore(), r.getSource().name(), r.isFinalResult(), r.getUpdatedAt());
    }

    public InternalResults forCourse(UUID courseId, UUID semesterId) {
        if (courseId == null || semesterId == null) throw ApiException.badRequest("invalid", "courseId and semesterId are required.");
        return new InternalResults(results.forCourse(courseId, semesterId).stream().map(InternalService::view).toList());
    }

    public InternalResults forStudent(UUID studentId, UUID semesterId) {
        List<Result> list = semesterId == null ? results.forStudent(studentId) : results.forStudent(studentId, semesterId);
        return new InternalResults(list.stream().map(InternalService::view).toList());
    }
}
