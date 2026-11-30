package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The quiz player (AS-03 … AS-07b), quiz results (AB-07, AB-07a, AB-07b) and short-answer marking (MK-05, MK-05b). */
public final class QuizDtos {
    private QuizDtos() {}

    /** A question as the student sees it: never the right answer. */
    public record PlayerQuestion(UUID id, int position, String type, String text, List<String> options, BigDecimal marks) {}

    public record AttemptStarted(
            UUID attemptId,
            int number,
            String token,
            Instant endsAt,
            long secondsLeft,
            boolean resumed,
            List<PlayerQuestion> questions,
            Map<UUID, String> answers
    ) {}

    public record AnswerIn(String token, String answer) {}

    public record TokenIn(String token) {}

    public record Saved(Instant savedAt, long secondsLeft) {}

    public record ResultQuestion(
            UUID id,
            int position,
            String type,
            String text,
            List<String> options,
            BigDecimal marks,
            String yourAnswer,
            Boolean right,
            String rightAnswer,
            BigDecimal awarded,
            String feedback
    ) {}

    public record AttemptResult(
            UUID attemptId,
            int number,
            String status,
            boolean autoSubmitted,
            Long secondsLeft,
            BigDecimal score,
            BigDecimal totalMarks,
            int toMark,
            boolean resultsShown,
            String resultsFrom,
            List<ResultQuestion> questions
    ) {}

    public record StudentRef(UUID id, String matricNumber, String fullName, String centreName) {}

    public record AttemptRow(StudentRef student, int attemptsUsed, int attemptLimit, BigDecimal bestScore, String status, String statusLabel) {}

    public record AttemptSummary(int attempted, int notAttempted, int toMark) {}

    public record AttemptPage(List<AttemptRow> items, int page, int size, long total, AttemptSummary summary) {}

    public record QuestionStat(int position, UUID questionId, String text, String type, Integer percentRight, String mostChosenWrong, int answered) {}

    public record QuestionStats(List<QuestionStat> items) {}

    public record ExtraAttemptIn(UUID studentId, String reason, Instant closesAt) {}

    public record ExtraAttemptView(UUID studentId, int attemptLimit, Instant closesAt) {}

    public record ShortAnswer(
            UUID attemptId,
            UUID questionId,
            int position,
            String question,
            String modelAnswer,
            BigDecimal marks,
            StudentRef student,
            String answer,
            BigDecimal awarded,
            String feedback
    ) {}

    public record ShortAnswerPage(List<ShortAnswer> items, int page, int size, long total, long marked, long toMark) {}

    public record MarkIn(BigDecimal marks, String feedback) {}

    public record MarkingDone(int marked, int toldStudents) {}
}
