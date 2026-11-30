package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Courses, quizzes and assignments for staff (AB-01 … AB-06). */
public final class AssessmentDtos {
    private AssessmentDtos() {}

    public record CourseRef(UUID id, String code, String title) {}

    public record SemesterRef(UUID id, String label) {}

    public record CourseItem(UUID id, String code, String title, String myRole, int assessments, int toMark, int onHold) {}

    public record CourseList(SemesterRef semester, List<CourseItem> items) {}

    public record AssessmentItem(
            UUID id,
            String kind,
            String title,
            String state,
            String stateLabel,
            Instant opensAt,
            Instant closesAt,
            String closesAtLabel,
            BigDecimal weight,
            BigDecimal totalMarks,
            String progress
    ) {}

    public record CourseView(
            CourseRef course,
            SemesterRef semester,
            String myRole,
            int caTotal,
            BigDecimal weightsTotal,
            boolean weightsOk,
            int onHold,
            List<AssessmentItem> items
    ) {}

    public record LevelIn(String label, BigDecimal marks) {}

    public record CriterionIn(String title, List<LevelIn> levels) {}

    /** Create or edit a quiz or an assignment; fields of the other kind are ignored. */
    public record AssessmentIn(
            String title,
            String instructions,
            Instant opensAt,
            Instant closesAt,
            Integer timeLimitMinutes,
            Integer attemptLimit,
            String showResults,
            String lateRule,
            Integer latePenaltyPercent,
            Instant lateClosesAt,
            Integer maxFileMb,
            List<String> allowedTypes,
            LocalDate markingDueOn,
            List<CriterionIn> rubric
    ) {}

    public record QuestionIds(List<UUID> questionIds) {}

    public record FileIn(String key, String fileName, Long size) {}

    public record UploadLink(String key, String url, String method, java.util.Map<String, String> headers, Instant expiresAt) {}

    public record LevelView(UUID id, String label, BigDecimal marks) {}

    public record CriterionView(UUID id, String title, BigDecimal maxMarks, List<LevelView> levels) {}

    public record BriefView(String fileName, String url) {}

    public record Person(UUID id, String name) {}

    public record GroupView(UUID centreId, String centreName, Person facilitator, int students) {}

    public record QuizPart(Integer timeLimitMinutes, int attemptLimit, String showResults, List<BankDtos.QuestionView> questions) {}

    public record AssignmentPart(
            String lateRule,
            Integer latePenaltyPercent,
            Instant lateClosesAt,
            int maxFileMb,
            List<String> allowedTypes,
            LocalDate markingDueOn,
            BriefView brief,
            List<CriterionView> rubric,
            BigDecimal rubricTotal,
            List<GroupView> groups,
            List<String> groupsWithoutFacilitator
    ) {}

    public record Can(boolean edit, boolean publish, boolean close, boolean delete, boolean mark, boolean release) {}

    public record AssessmentView(
            UUID id,
            String kind,
            CourseRef course,
            SemesterRef semester,
            String title,
            String instructions,
            String status,
            String state,
            String stateLabel,
            Instant opensAt,
            String opensAtLabel,
            Instant closesAt,
            String closesAtLabel,
            BigDecimal weight,
            BigDecimal totalMarks,
            QuizPart quiz,
            AssignmentPart assignment,
            Can can
    ) {}

    public record WeightIn(UUID assessmentId, BigDecimal weight) {}

    public record WeightsIn(List<WeightIn> items) {}
}
