package com.odel.academic.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** B11 close the semester: what the other services answer, and the close check, preview and result the web shows. */
public final class CloseDtos {
    private CloseDtos() {}

    // ---------------------------------------------------------------- what the other services answer

    /** registration-service GET /internal/registration/semesters/{id}/close. */
    public record RegistrationClose(
            UUID semesterId,
            int registered,
            List<RegisteredCourse> courses,
            int lateRequestsPending,
            int changeRequestsPending,
            Integer registeredNotPaid) {}

    public record RegisteredCourse(UUID courseId, String code, String title, int students) {}

    /** results-service GET /internal/results/semesters/{id}/close. */
    public record ResultsClose(
            UUID semesterId,
            List<ResultSheet> sheets,
            int changeRequestsPending,
            List<OpenIncomplete> incompletes,
            List<Outcome> outcomes) {}

    public record ResultSheet(UUID courseId, String courseCode, String status) {}

    public record OpenIncomplete(UUID studentId, String matricNumber, String fullName, UUID courseId, String courseCode) {}

    public record CarryCourse(
            UUID courseId,
            String courseCode,
            String courseTitle,
            int units,
            int semester,
            String reason) {}

    public record Outcome(
            UUID studentId,
            String matricNumber,
            String fullName,
            Integer level,
            BigDecimal gpa,
            BigDecimal cgpa,
            String standing,
            List<CarryCourse> carryOvers,
            String graduation,
            String degreeClass,
            List<String> graduationReasons) {}

    /** exam-service GET /internal/exam/exams?semesterId=. */
    public record Exam(UUID id, UUID courseId, String courseCode, String status) {}

    public record Exams(List<Exam> items) {}

    /** cbt-service GET /internal/cbt/unsynced. */
    public record UnsyncedExam(UUID examId, int attempts) {}

    public record Unsynced(List<UnsyncedExam> items) {}

    /** live-service and centre-service: what is planned after the close. */
    public record LiveUpcoming(int classes, List<String> courses) {}

    public record TutorialsUpcoming(int tutorials, List<String> centres) {}

    /** payment-service GET /internal/payments/semesters/{id}/fee: the provider's fee. Only the amount, never the split. */
    public record SemesterFee(UUID semesterId, BigDecimal amount, String amountLabel) {}

    /** student-service GET /internal/students/roster. */
    public record StudentRef(
            UUID id,
            UUID userId,
            String matricNumber,
            String fullName,
            String firstName,
            String email,
            UUID programmeId,
            String programmeCode,
            String programmeName,
            int level,
            UUID centreId,
            String centreCode,
            String centreName,
            String status) {}

    public record Roster(List<StudentRef> items) {}

    /** results-service GET /internal/results/students/{id}: the student's published semesters. */
    public record TermBrief(UUID semesterId, String label, BigDecimal gpa, BigDecimal cgpa, String standing, String status) {}

    public record StudentResults(UUID studentId, List<TermBrief> terms, BigDecimal cgpa, List<String> carryOvers) {}

    // ---------------------------------------------------------------- the web: close check, preview, result

    public record SemesterRef(
            UUID id,
            UUID sessionId,
            String sessionName,
            int number,
            String label,
            String status,
            LocalDate startsOn,
            LocalDate endsOn,
            Instant closedAt,
            String closedByName) {}

    /** One row of an item's list: a course, a student or a request group; id is what the linked screen opens. */
    public record CheckEntry(UUID id, String label, String detail) {}

    /**
     * One line of the checklist. state DONE, WARNING or BLOCKING; link is the web path that fixes it; list has at most 50 rows
     * (count is the full number).
     */
    public record CheckItem(
            String key,
            String state,
            int count,
            String title,
            String message,
            String link,
            List<CheckEntry> list) {}

    public record CloseCheck(
            SemesterRef semester,
            boolean canClose,
            int blocking,
            int warnings,
            List<CheckItem> items) {}

    /** What the close does (the preview) or did (the result). */
    public record Effects(
            int registrationsFrozen,
            int coursesArchived,
            int liveClassesCancelled,
            int tutorialsCancelled,
            int carryOverStudents,
            int carryOverCourses,
            int probation,
            int advisedToWithdraw,
            int eligibleToGraduate,
            int studentsTold,
            int staffTold) {}

    public record CloseIn(Boolean confirm) {}

    /** result: "preview", "closed" or "already_closed". */
    public record CloseResult(
            String result,
            SemesterRef semester,
            boolean canClose,
            List<CheckItem> blocking,
            Effects effects,
            String message) {}

    /** The read-only notice for coordinators, lecturers and other staff; null fields when nothing is closed. */
    public record CloseNotice(SemesterRef semester, String message) {}

    // ---------------------------------------------------------------- open the 2nd semester

    public record RegistrationIn(LocalDate opensOn, LocalDate closesOn, LocalDate lateClosesOn) {}

    /** No fee: the platform fee is the provider's setting (a "fee" sent here is ignored). */
    public record OpenIn(LocalDate startsOn, LocalDate endsOn, RegistrationIn registration, Boolean confirm) {}

    public record FeeView(BigDecimal amount, String amountLabel) {}

    /** The form (GET) and the result (POST); fee is the provider's, read-only. canOpen false with reason while the 1st semester is open. */
    public record OpenView(
            SemesterRef semester,
            SemesterRef previous,
            RegistrationIn registration,
            FeeView fee,
            boolean canOpen,
            String reason,
            Instant openedAt,
            String openedByName) {}
}
