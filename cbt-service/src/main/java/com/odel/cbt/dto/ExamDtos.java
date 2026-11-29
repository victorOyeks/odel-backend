package com.odel.cbt.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The interface to exam-service (/internal/exam/**, docs/api-b5-exam.md section 7), as cbt-service reads and sends it
 * (docs/api-b5-cbt.md section 9).
 */
public final class ExamDtos {
    private ExamDtos() {}

    public record ExamInfo(UUID id, UUID courseId, String courseCode, String courseTitle, UUID semesterId, String mode, Integer durationMinutes,
                           Integer totalMarks, String status, String title) {}

    public record ExamList(List<ExamInfo> items) {}

    /** {@code variant}: 0 for the first sitting, 1, 2… for a make-up (a fresh draw). */
    public record PaperIn(UUID examId, UUID studentId, UUID attemptId, int variant) {}

    /** The paper as exam-service answers it (kept whole for the browser), with what cbt-service needs from it. */
    public record Paper(String paperId, String version, String checksum, JsonNode paper) {}

    /** One answer as exam-service takes it: the chosen option ids (objective) or the text (theory). */
    public record SubmittedAnswer(String questionId, List<String> optionIds, String text, int seq, Instant answeredAt) {}

    /** {@code reason}: SUBMITTED, TIME_UP, ENDED_BY_INVIGILATOR or LATE_SYNC; {@code kind} is cbt-service's own word for it. */
    public record Submission(UUID attemptId, UUID examId, UUID studentId, String paperId, String paperVersion, Instant submittedAt, String reason,
                             String kind, boolean late, List<SubmittedAnswer> answers) {}

    public record Absences(UUID examId, List<UUID> studentIds) {}
}
