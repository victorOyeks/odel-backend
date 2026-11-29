package com.odel.results.dto;

import com.odel.results.dto.SheetDtos.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Requests and responses: approvals, Senate, broadsheets and summaries (RS-08 … RS-13c, RS-17 …). */
public final class ApprovalDtos {
    private ApprovalDtos() {}

    public record InboxSheet(UUID id, CourseView course, String lecturer, int students, Integer passRate, Instant waitingSince, String waitingLabel, List<String> flags) {}

    public record Group(String key, String label, Named department, Named faculty, UUID semesterId, String semesterLabel, List<InboxSheet> sheets, int coursesIn,
                        int coursesTotal, int students, String summary) {}

    public record Inbox(SemesterRef semester, String step, String stepLabel, List<Group> groups, List<ChangeDtos.ChangeView> changes, Counts counts) {}

    public record Counts(int sheets, int changes) {}

    public record CommentIn(String comment) {}

    public record BulkApproveIn(UUID semesterId, UUID departmentId, UUID facultyId, Boolean confirm) {}

    public record BulkApproved(int approved, int notYetHere, String nextStep, String message) {}

    public record BulkReturnIn(List<UUID> sheetIds, String comment) {}

    public record BulkReturned(int returned, String message) {}

    public record SenateIn(UUID semesterId, String decision, String minuteRef, LocalDate meetingOn, String comment, List<UUID> sheetIds) {}

    public record SenateDecisionView(UUID id, String decision, String minuteRef, LocalDate meetingOn, String comment, String recordedBy, Instant at, int sheets) {}

    public record FacultyCount(UUID id, String name, int sheets) {}

    public record Waiting(int sheets, int students, List<FacultyCount> faculties) {}

    public record WaitingDepartment(UUID id, String name, int count, int students, List<InboxSheet> sheets) {}

    public record WaitingFaculty(UUID id, String name, int count, int students, List<WaitingDepartment> departments) {}

    /** RS-17a: what waits for Senate, by faculty and department. */
    public record SenateWaiting(SemesterRef semester, int sheets, int students, String summary, List<WaitingFaculty> faculties) {}

    public record SenateView(Waiting waiting, List<SenateDecisionView> decisions, List<ChangeDtos.ChangeView> changesToNote) {}

    public record NoteIn(List<UUID> ids, String minuteRef) {}

    public record Noted(int noted) {}

    public record BroadCourse(UUID id, String code, int units, String status, String statusLabel) {}

    public record Cell(UUID courseId, String code, Integer total, String grade, boolean missing) {}

    public record GraduationView(String status, String degreeClass, List<String> reasons) {}

    public record BroadStudent(UUID studentId, String matricNumber, String fullName, String centre, String programme, List<Cell> cells, int units,
                               BigDecimal gpa, BigDecimal cgpa, boolean provisional, String standing, List<String> flags, GraduationView graduation) {}

    public record Eligible(int eligible, int of) {}

    public record Cards(int students, int coursesIn, int coursesTotal, Integer passRate, int probation, int carryOvers, Eligible eligibleToGraduate) {}

    public record Broadsheet(Named department, Integer level, SemesterRef semester, boolean finalLevel, List<BroadCourse> courses, List<BroadStudent> students, Cards cards) {}

    public record SummaryRow(UUID id, String name, int sheets, int approvedHere, int students, Integer passRate, int probation, String status, String statusLabel) {}

    public record Summary(SemesterRef semester, String groupBy, List<SummaryRow> rows, SummaryRow totals) {}
}
