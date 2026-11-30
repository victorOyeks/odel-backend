package com.odel.academic.dto;

import com.odel.academic.dto.SessionDtos.SemesterIn;
import com.odel.academic.dto.SessionDtos.SessionView;
import com.odel.academic.dto.StaffingDtos.Skipped;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** B11 start the next session: the wizard's steps (dates → copy review → promotion preview → confirm) and the undo. */
public final class NextSessionDtos {
    private NextSessionDtos() {}

    public record Named(UUID id, String name) {}

    // ---------------------------------------------------------------- step 1: dates and fee

    /** No fee: the platform fee is the provider's setting (a "fee" sent here is ignored). */
    public record NextIn(String name, List<SemesterIn> semesters) {}

    public record FeeView(BigDecimal amount, String amountLabel) {}

    /**
     * from: the active session; draft: the next session once created (null before). canStart false with reason while the active
     * session's 2nd semester is open. suggested*: one year on from the active session, for the empty form. fee: the provider's fee, read-only.
     */
    public record NextView(
            SessionView from,
            SessionView draft,
            boolean canStart,
            String reason,
            String suggestedName,
            List<SemesterIn> suggestedSemesters,
            FeeView fee) {}

    // ---------------------------------------------------------------- step 2: what was copied

    public record LevelCourses(int level, int semester, int courses) {}

    public record StaffingCopy(int copied, int lecturers, int facilitators, int examOfficers, int coordinators, List<Skipped> skipped) {}

    /** kind COURSE or CENTRE; id opens it on the staffing screen with the new session. */
    public record AttentionItem(String kind, UUID id, String label, String issue) {}

    public record CopyReview(
            Named session,
            Named from,
            int courses,
            List<LevelCourses> coursesByLevel,
            StaffingCopy staffing,
            int needsAttentionCount,
            List<AttentionItem> needsAttention,
            String grading,
            String roles,
            String editPath) {}

    // ---------------------------------------------------------------- step 3: promotion preview

    public record PromotionCounts(int students, int promoted, int stayed, int graduating) {}

    /** One programme and level: how many move up (toLevel), stay or graduate. */
    public record LevelRow(
            UUID programmeId,
            String programme,
            int level,
            int students,
            int promoted,
            int stayed,
            int graduating,
            int toLevel) {}

    /** outcome STAY or GRADUATE, with the reason in words. */
    public record ExceptionRow(
            UUID studentId,
            String matricNumber,
            String fullName,
            String programme,
            int level,
            String outcome,
            String reason) {}

    public record AppliedView(
            UUID id,
            String status,
            Instant appliedAt,
            String appliedByName,
            Instant undoUntil,
            boolean canUndo,
            Instant undoneAt,
            String undoneByName,
            PromotionCounts counts) {}

    /** Before the start: the counts and exceptions (paged). After: applied (counts from the record) and no recount. */
    public record PromotionPreview(
            Named session,
            Named from,
            PromotionCounts counts,
            List<LevelRow> byProgramme,
            List<ExceptionRow> exceptions,
            int page,
            int size,
            long exceptionsTotal,
            AppliedView applied,
            boolean canStart,
            String reason) {}

    // ---------------------------------------------------------------- step 4: start, and undo

    public record ConfirmIn(Boolean confirm) {}

    /** result: "started" or "already_started". */
    public record StartResult(String result, SessionView session, AppliedView promotion, String message) {}

    /** One student's level and status before and after (kept for undo). */
    public record Change(UUID studentId, int fromLevel, int toLevel, String fromStatus, String toStatus) {}
}
