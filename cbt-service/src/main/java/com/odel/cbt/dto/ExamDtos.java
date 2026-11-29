package com.odel.cbt.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The interface to exam-service (/internal/exam/**), as cbt-service reads and sends it (docs/api-b5-cbt.md section 9). */
public final class ExamDtos {
    private ExamDtos() {}

    public record ExamInfo(UUID id, UUID courseId, String courseCode, String courseTitle, UUID semesterId, String mode, Integer durationMinutes,
                           Integer totalMarks, String status, String title) {}

    public record ExamList(List<ExamInfo> items) {}

    public record PaperIn(UUID examId, UUID studentId, UUID attemptId) {}

    /** {@code paper} is kept as exam-service gives it (no answers); question ids are read from every questions[].id inside it. */
    public record Paper(String paperId, UUID examId, String version, String checksum, JsonNode paper) {}

    public record SubmittedAnswer(String questionId, JsonNode answer, int seq, Instant answeredAt) {}

    public record Submission(UUID attemptId, UUID examId, UUID studentId, String paperId, String paperVersion, Instant submittedAt, String kind,
                             boolean late, List<SubmittedAnswer> answers) {}
}
