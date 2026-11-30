package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The student's side (AS-00 … AS-18b, E-35 … E-48) apart from the quiz player (QuizDtos). */
public final class StudentDtos {
    private StudentDtos() {}

    public record CourseRef(UUID id, String code, String title) {}

    public record MyItem(
            UUID id,
            String kind,
            CourseRef course,
            String title,
            String state,
            Instant closesAt,
            String closesAtLabel,
            String myStatus,
            String myStatusLabel,
            String score
    ) {}

    public record MyCounts(int all, int todo, int done) {}

    public record MyList(List<MyItem> items, MyCounts counts) {}

    public record MyAttempt(UUID id, int number, BigDecimal score, Instant submittedAt, int toMark) {}

    public record MyQuiz(
            Integer timeLimitMinutes,
            int attemptLimit,
            int attemptsUsed,
            UUID activeAttemptId,
            boolean canStart,
            String cannotStartReason,
            List<MyAttempt> attempts
    ) {}

    public record RubricLine(String title, BigDecimal maxMarks) {}

    public record CriterionResult(String title, BigDecimal maxMarks, String level, BigDecimal marks, String comment) {}

    public record MySubmission(
            UUID id,
            String fileName,
            long sizeBytes,
            Instant submittedAt,
            String submittedAtLabel,
            boolean late,
            int version,
            String receiptCode,
            String status,
            BigDecimal mark,
            BigDecimal penalty,
            BigDecimal finalMark,
            String feedback,
            List<CriterionResult> criteria
    ) {}

    public record MyExtension(String status, LocalDate askedFor, Instant newDueAt, String newDueAtLabel, String note) {}

    public record MyAssignment(
            Instant dueAt,
            String dueAtLabel,
            String lateRule,
            Integer latePenaltyPercent,
            Instant lateClosesAt,
            int maxFileMb,
            List<String> allowedTypes,
            AssessmentDtos.BriefView brief,
            List<RubricLine> rubric,
            MySubmission submission,
            MyExtension extension,
            boolean canSubmit,
            String cannotSubmitReason
    ) {}

    public record MyAssessment(
            UUID id,
            String kind,
            CourseRef course,
            String title,
            String instructions,
            String state,
            Instant opensAt,
            Instant closesAt,
            String closesAtLabel,
            BigDecimal totalMarks,
            MyQuiz quiz,
            MyAssignment assignment
    ) {}

    public record UploadIn(String fileName, Long size) {}

    public record SubmitIn(String key, String fileName) {}

    public record Receipt(String receiptCode, Instant submittedAt, String submittedAtLabel, boolean late, int version, String fileName, long sizeBytes) {}

    public record ExtensionRequestIn(String reason, LocalDate askedFor) {}

    public record CourseworkLine(String title, BigDecimal weight, BigDecimal mark, BigDecimal totalMarks, BigDecimal counts, String tag) {}

    public record CourseworkCourse(CourseRef course, int caTotal, BigDecimal ca, boolean complete, List<CourseworkLine> lines, boolean sentToResults) {}

    public record Coursework(List<CourseworkCourse> items) {}
}
