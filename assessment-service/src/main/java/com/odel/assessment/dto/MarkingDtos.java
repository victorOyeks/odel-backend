package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Marking (MK-00 … MK-08b), originality (MK-03, MK-03b), extensions (MK-04, MK-04b). */
public final class MarkingDtos {
    private MarkingDtos() {}

    public record StudentRef(UUID id, String matricNumber, String fullName, String centreName) {}

    public record MarkingItem(
            UUID assessmentId,
            String title,
            String courseCode,
            String courseTitle,
            UUID centreId,
            String centreName,
            int submitted,
            int marked,
            int toMark,
            int onHold,
            int late,
            LocalDate markingDueOn,
            String status
    ) {}

    public record MarkingList(List<MarkingItem> items) {}

    public record GroupRow(
            UUID centreId,
            String centreName,
            String facilitator,
            int students,
            int submitted,
            int marked,
            int onHold,
            int late,
            BigDecimal averageMark,
            LocalDate markingDueOn,
            boolean behind
    ) {}

    public record GroupList(List<GroupRow> items) {}

    public record SubmissionRow(
            UUID id,
            StudentRef student,
            Instant submittedAt,
            String submittedAtLabel,
            boolean late,
            Instant extensionTo,
            String status,
            String statusLabel,
            BigDecimal mark,
            BigDecimal finalMark,
            Integer similarityPercent,
            boolean flagged,
            boolean onHold
    ) {}

    public record SubmissionCounts(long submitted, long notMarked, long marked, long late, long flagged, long released, long notSubmitted) {}

    public record SubmissionPage(List<SubmissionRow> items, int page, int size, long total, SubmissionCounts counts) {}

    public record FileView(String fileName, long sizeBytes, String url) {}

    public record LevelView(UUID id, String label, BigDecimal marks) {}

    public record CriterionMark(UUID id, String title, BigDecimal maxMarks, List<LevelView> levels, UUID chosenLevelId, String comment) {}

    public record OriginalitySummary(String status, Integer similarityPercent, boolean flagged, String decision) {}

    public record AssessmentRef(UUID id, String title, BigDecimal totalMarks, Integer latePenaltyPercent) {}

    public record SubmissionDetail(
            UUID id,
            AssessmentRef assessment,
            StudentRef student,
            Instant submittedAt,
            String submittedAtLabel,
            boolean late,
            int version,
            String receiptCode,
            FileView file,
            String status,
            List<CriterionMark> rubric,
            String feedback,
            BigDecimal mark,
            BigDecimal penalty,
            BigDecimal finalMark,
            String markedBy,
            OriginalitySummary originality
    ) {}

    public record CriterionIn(UUID criterionId, UUID levelId, String comment) {}

    public record MarkIn(List<CriterionIn> criteria, String feedback, String reason) {}

    public record ReleaseIn(Boolean confirm) {}

    /** A preview fills willRelease and notMarked; a release fills released. */
    public record ReleaseResult(Integer willRelease, int onHold, Integer notMarked, Integer released) {}

    public record Source(String label, int percent, String sessionName) {}

    public record Passage(String text, String source) {}

    public record OriginalityReport(
            String status,
            Integer similarityPercent,
            boolean flagged,
            Instant checkedAt,
            List<Source> sources,
            List<Passage> passages,
            String decision,
            String decisionNote
    ) {}

    public record OriginalityIn(String decision, String note) {}

    public record OnHoldItem(UUID submissionId, String assessmentTitle, StudentRef student, String centreName, Integer similarityPercent,
                             String topSource, String status) {}

    public record OnHoldList(List<OnHoldItem> items) {}

    public record ExtensionView(
            UUID id,
            StudentRef student,
            String reason,
            LocalDate askedFor,
            Instant askedAt,
            String status,
            Instant newDueAt,
            String newDueAtLabel,
            String decidedBy,
            String note
    ) {}

    public record ExtensionList(List<ExtensionView> items) {}

    public record GrantIn(UUID studentId, Instant newDueAt, String reason) {}

    public record DecideIn(String decision, Instant newDueAt, String note) {}
}
