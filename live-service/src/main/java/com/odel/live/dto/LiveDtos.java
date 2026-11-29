package com.odel.live.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request and response bodies of /api/v1/live/** (docs/api-b4-live.md). */
public final class LiveDtos {
    private LiveDtos() {}

    // ---- Google account
    public record GoogleStatus(String mode, String status, String email, Instant connectedAt, String message, String defaultMode,
                               String staffSignIn, boolean canRecord, String recordingNote) {}

    // ---- courses and scheduling
    public record SemesterRef(UUID id, String label, LocalDate startsOn, LocalDate endsOn) {}

    public record Person(UUID id, String fullName) {}

    public record CourseOption(UUID courseId, String code, String title, int students, String label, boolean canSchedule, Person lecturer) {}

    public record CourseList(SemesterRef semester, List<CourseOption> items) {}

    public record ScheduleIn(UUID courseId, UUID semesterId, String title, LocalDate date, String startTime, Integer durationMinutes,
                             Boolean repeatWeekly, LocalDate until, String note, String mode, String meetingUrl, Boolean notifyStudents,
                             Boolean allowClash) {}

    public record ClashView(LocalDate date, String label, String with, String kind) {}

    public record Suggestion(String startTime, String label) {}

    /** {@code problems}: field → message while the drawer is half filled (the same checks as scheduling); then no dates and no clashes. */
    public record Preview(List<LocalDate> dates, int count, String untilLabel, String buttonLabel, List<ClashView> clashes, Suggestion suggestion,
                          Map<String, String> problems) {}

    public record SeriesView(UUID id, String mode, String modeLabel, String linkStatus, String joinUrl, int count, LocalDate until) {}

    public record Scheduled(SeriesView series, List<ClassView> classes, String message) {}

    public record Told(int count, Instant at, String label) {}

    /** dayBeforeNote / soonNote: why a reminder was skipped or stopped (null when it is sent or still due). */
    public record ReminderView(String dayBefore, Instant dayBeforeAt, String dayBeforeNote, String soon, Instant soonAt, String soonNote, String label) {}

    public record Moved(Instant from, String fromLabel, Instant at, String message) {}

    public record Cancelled(Instant at, String by, String message, Integer told) {}

    public record AttendanceSummary(String status, String source, int present, int absent, int namesToCheck, int total, String label) {}

    public record RecordingState(String status, String statusLabel, UUID itemId, UUID offeringId, Integer weekNumber, Integer durationSeconds,
                                 Long sizeBytes, Integer checksLeft, String message) {}

    public record CourseRef(UUID id, String code, String title) {}

    public record ClassView(UUID id, UUID seriesId, int number, int ofCount, CourseRef course, String title, String note, LocalDate date,
                            String startTime, String endTime, Instant startsAt, Instant endsAt, int durationMinutes, String whenLabel,
                            String mode, String modeLabel, String linkProvider, String joinUrl, String linkStatus, String linkError,
                            String access, String accessLabel,
                            String status, String state, String stateLabel, boolean canStart, boolean canEdit, int students, Told told,
                            ReminderView reminders, Moved moved, Cancelled cancelled, AttendanceSummary attendance, RecordingState recording,
                            String message) {}

    public record ClassList(List<ClassView> items, Counts counts, String subtitle) {}

    public record Counts(int upcoming, int past) {}

    public record EditIn(String scope, String title, String note, Boolean notifyStudents) {}

    public record MoveIn(String scope, LocalDate date, String weekday, String startTime, Integer durationMinutes, String message, Boolean allowClash) {}

    public record CancelIn(String scope, String message) {}

    public record Changed(List<ClassView> classes, String message) {}

    public record LinkIn(String meetingUrl) {}

    public record StartOut(String url) {}

    // ---- attendance
    public record ChangeView(String by, String reason, Instant at, String fromStatus) {}

    public record AttendanceRow(UUID studentId, String fullName, String matricNumber, String centre, Instant joinedAt, Instant leftAt,
                                String joinedLabel, String leftLabel, int minutes, String status, String statusLabel, boolean late, ChangeView changed) {}

    public record AttendanceCounts(int all, int present, int absent, int namesToCheck, int late, int changed) {}

    public record AttendanceList(String status, String source, String rule, AttendanceCounts counts, List<AttendanceRow> items) {}

    public record StudentPick(UUID studentId, String fullName, String matricNumber) {}

    public record NameView(UUID id, String name, int minutes, String joinedLabel, String state, StudentPick matchedTo, List<StudentPick> suggestions) {}

    public record NameList(List<NameView> items) {}

    public record MatchIn(List<Match> matches) {}

    public record Match(UUID nameId, UUID studentId) {}

    public record MatchOut(int matched, String message, AttendanceCounts counts) {}

    public record ChangeIn(String status, String reason) {}

    public record UploadIn(String fileName, String contentType, Long size) {}

    public record UploadLink(String key, String uploadUrl, String method, java.util.Map<String, String> headers, Instant expiresAt) {}

    public record CsvIn(String key, String fileName) {}

    public record CsvResult(String format, int rows, int participants, int matched, int namesToCheck, AttendanceCounts summary, String message) {}

    public record ByStudentRow(UUID studentId, String fullName, String matricNumber, String centre, int attended, int held, int percent,
                               String label, boolean flag) {}

    public record ByStudent(int classesHeld, List<ByStudentRow> items) {}

    // ---- recordings
    public record AttachIn(UUID itemId) {}

    // ---- students
    public record MyAttendance(String status, int minutes, String label) {}

    public record MyRecording(String status, UUID itemId, UUID offeringId, Integer weekNumber, String label) {}

    public record StudentClass(UUID id, CourseRef course, String title, String note, String lecturer, LocalDate date, String startTime,
                               String endTime, Instant startsAt, Instant endsAt, String whenLabel, String status, String state, String modeLabel,
                               Instant joinOpensAt, boolean joinOpen, String joinLabel, String joinAs, String joinAdvice, Moved moved,
                               Cancelled cancelled, MyAttendance attendance, MyRecording recording, String reminders) {}

    public record Week(LocalDate from, LocalDate to, String weekLabel, List<StudentClass> items) {}

    public record JoinOut(String url, String joinAs, String advice, String fallback) {}

    public record RecordingRow(UUID classId, CourseRef course, String title, LocalDate date, String label, String status, UUID itemId,
                               UUID offeringId, Integer weekNumber, Integer durationSeconds, Long sizeBytes, String sizeLabel) {}

    public record Recordings(List<RecordingRow> items) {}

    public record Summary(StudentClass liveNow, StudentClass next, StudentClass missed) {}
}
