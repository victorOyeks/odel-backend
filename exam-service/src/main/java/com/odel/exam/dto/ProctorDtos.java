package com.odel.exam.dto;

import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ExamDtos.PaperQuestion;
import com.odel.exam.dto.ExamDtos.Section;
import com.odel.exam.dto.ExamDtos.SemesterRef;
import com.odel.exam.service.FlagRules.Flag;
import com.odel.exam.service.Model.Answer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** B10 online proctored exams: the rules (PR-03), the student's sitting (PX-01 … PX-07) and the review (PR-01, PR-02, PR-02b, PR-04). */
public final class ProctorDtos {
    private ProctorDtos() {}

    // ---- PR-03 rules (exam officer)

    public record RulesIn(
            Boolean online,
            Instant opensAt,
            Instant closesAt,
            Integer snapshotIntervalSeconds,
            Integer snapshotGapMinutes,
            Integer snapshotMaxKb,
            Integer maxWarnings,
            Integer allowedTabSwitches,
            Integer keepSnapshotsDays) {}

    public record RulesView(
            UUID examId,
            CourseView course,
            String status,
            boolean online,
            Instant opensAt,
            Instant closesAt,
            String windowLabel,
            int durationMinutes,
            int snapshotIntervalSeconds,
            int snapshotGapMinutes,
            int snapshotMaxKb,
            int maxWarnings,
            int allowedTabSwitches,
            int keepSnapshotsDays,
            long sittingsStarted,
            boolean canEdit,
            String message) {}

    // ---- the student (PX-01 … PX-07)

    public record CheckIn(Boolean cameraAllowed, String browser, Boolean browserSupported, Integer screenWidth, Integer screenHeight) {}

    public record ConsentIn(Boolean agreed) {}

    public record StartIn(String deviceId) {}

    public record AnswersIn(List<Answer> answers) {}

    public record SnapshotLinkIn(String contentType, Long size) {}

    public record SnapshotLink(String key, String url, String method, Map<String, String> headers, Instant expiresAt, int maxKb) {}

    public record SnapshotIn(String key, Instant takenAt) {}

    public record EventIn(String type, Instant at, String detail) {}

    public record Warning(int warnings, int maxWarnings, int warningsLeft, boolean submitted, String message) {}

    /** The student's view of an online exam: what she must do next and, once decided, the review's outcome. */
    public record MyExam(
            UUID examId,
            CourseView course,
            String title,
            Instant opensAt,
            Instant closesAt,
            String windowLabel,
            int durationMinutes,
            int snapshotIntervalSeconds,
            int maxWarnings,
            String step,
            String stepLabel,
            MySitting sitting) {}

    public record MyExams(List<MyExam> items) {}

    public record MySitting(
            UUID id,
            String status,
            boolean checked,
            boolean consented,
            Instant startedAt,
            Instant endsAt,
            long secondsLeft,
            int warnings,
            int warningsLeft,
            Instant submittedAt,
            String receipt,
            String result,
            String resultLabel,
            String resultNote) {}

    /** After start or resume: the sitting, her paper (no answers, no topics) and the answers she has saved so far. */
    public record Started(
            MySitting sitting,
            UUID paperId,
            int durationMinutes,
            double totalMarks,
            List<Section> sections,
            List<PaperQuestion> questions,
            List<Answer> answers,
            int snapshotIntervalSeconds,
            int snapshotMaxKb,
            boolean resumed) {}

    public record Saved(int answers, Instant savedAt, long secondsLeft) {}

    // ---- the review (exam officer)

    public record OnlineExamRow(
            UUID examId,
            CourseView course,
            String title,
            Instant opensAt,
            String windowLabel,
            long sittings,
            long submitted,
            long toReview,
            long cleared,
            long referred,
            String reviewedLabel) {}

    public record OnlineExams(SemesterRef semester, List<OnlineExamRow> items) {}

    public record StudentRef(UUID id, String matricNumber, String fullName, String centre) {}

    public record QueueRow(
            UUID sittingId,
            StudentRef student,
            Instant startedAt,
            Instant submittedAt,
            String submitReason,
            int warnings,
            int tabSwitches,
            int snapshots,
            List<Flag> flags,
            String review,
            String reviewLabel) {}

    public record Queue(OnlineExamRow exam, List<QueueRow> items, int page, int size, long total, String showingLabel) {}

    public record TimelineItem(Instant at, String kind, String label, String detail) {}

    public record Photo(UUID id, Instant takenAt, long sizeBytes, String url) {}

    public record Check(boolean cameraOk, String browser, boolean browserOk, Integer screenWidth, Integer screenHeight, Instant checkedAt) {}

    public record Decision(String status, String label, String note, String by, Instant at) {}

    public record SittingDetail(
            UUID id,
            UUID examId,
            CourseView course,
            StudentRef student,
            String status,
            Check check,
            Instant consentAt,
            Instant startedAt,
            Instant endsAt,
            Instant submittedAt,
            String submitReason,
            int warnings,
            int tabSwitches,
            int otherDevices,
            int snapshotCount,
            List<Flag> flags,
            Decision review,
            Decision outcome,
            List<TimelineItem> timeline,
            List<Photo> photos,
            boolean canDecide,
            boolean canRecordOutcome) {}

    public record DecisionIn(String decision, String note) {}

    public record OutcomeIn(String outcome, String note) {}
}
