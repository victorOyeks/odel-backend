package com.odel.exam.dto;

import com.odel.exam.service.Model.GuidePoint;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Question banks, questions and imports (XO-01 … XO-04c). */
public final class BankDtos {
    private BankDtos() {}

    public record CourseView(UUID id, String code, String title) {}

    public record Counts3(long easy, long medium, long hard) {}

    public record Change(String by, Instant at, String label) {}

    public record BankRow(CourseView course, UUID bankId, String status, long questions, long topics, Counts3 approved, long awaitingReview,
                          long returned, Change lastChange, LocalDate lockedUntil, String statusLabel, boolean canManage, boolean canAdd) {}

    public record BankList(List<BankRow> items, String empty) {}

    public record BankIn(UUID courseId, List<String> topics, Boolean reviewRequired) {}

    public record TopicView(UUID id, String name, int position, Counts3 approved, long total) {}

    public record BankCounts(long all, long approved, long awaitingReview, long returned, long retired, long theory) {}

    public record LockView(Instant lockedAt, String lockedBy, LocalDate until, String label) {}

    public record BankCan(boolean add, boolean review, boolean lock, boolean settings) {}

    public record BankView(UUID id, CourseView course, String status, int version, boolean reviewRequired, List<TopicView> topics,
                           BankCounts counts, LockView lock, String subtitle, BankCan can, String message) {}

    public record TopicIn(UUID id, String name) {}

    public record SettingsIn(List<TopicIn> topics, Boolean reviewRequired) {}

    public record LockIn(LocalDate until) {}

    public record UnlockIn(String reason) {}

    // ---- questions
    public record TopicRef(UUID id, String name) {}

    public record QuestionRow(UUID id, int number, String text, String type, String typeLabel, TopicRef topic, String difficulty, double marks,
                              String status, String statusLabel, int usedInExams, String author, Instant updatedAt) {}

    public record QuestionCounts(long all, long awaitingReview, long returned, long approved, long retired) {}

    public record QuestionPage(List<QuestionRow> items, int page, int size, long total, QuestionCounts counts) {}

    public record OptionView(String id, String text, boolean correct) {}

    public record Person(UUID id, String fullName) {}

    public record QuestionCan(boolean edit, boolean review, boolean retire) {}

    public record QuestionView(UUID id, UUID bankId, int number, int version, String type, String text, List<OptionView> options, TopicRef topic,
                               String difficulty, double marks, List<GuidePoint> markingGuide, String guideNote, String status, String statusLabel,
                               String reviewComment, String reviewedBy, Instant reviewedAt, Person author, Instant createdAt, Instant updatedAt,
                               int usedInExams, Object stats, QuestionCan can, String message) {}

    public record OptionIn(String id, String text, Boolean correct) {}

    public record QuestionIn(String type, String text, List<OptionIn> options, Boolean answer, UUID topicId, String difficulty, Double marks,
                             List<GuidePoint> markingGuide, String guideNote) {}

    public record NextRef(UUID id, int number) {}

    public record ReviewResult(QuestionView question, NextRef next) {}

    public record ReturnIn(String comment) {}

    public record BulkApproveIn(List<UUID> ids, Boolean all) {}

    public record BulkApproveResult(int approved, String message) {}

    // ---- import
    public record UploadIn(String fileName, Long size) {}

    public record UploadLink(String key, String url, String method, Map<String, String> headers, Instant expiresAt) {}

    public record ImportIn(String key, String fileName) {}

    public record RowIn(String type, String topic, String difficulty, String marks, String text, List<String> options, String answer, String markingGuide) {}

    public record ImportView(UUID id, String fileName, String status, int rowsInFile, int ready, int needFixing, int skipped, int added,
                             List<com.odel.exam.service.ImportRows.Row> rows, Instant checkedAt, String checkedBy, String message) {}
}
