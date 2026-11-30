package com.odel.centre.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** B10 centre tools: the room timetable and bookings (CT-01, CT-01b, CT-02, CT-02b) and the centre issues log (CT-03 … CT-05b). */
public final class OperationsDtos {
    private OperationsDtos() {}

    public record Ref(UUID id, String name) {}

    // ---- timetable

    public record BookingIn(
            UUID roomId,
            String type,
            UUID courseId,
            String title,
            LocalDate date,
            String startTime,
            String endTime,
            Integer repeatWeeks) {}

    public record CancelIn(String reason, Boolean series) {}

    public record OutOfUseIn(String reason) {}

    public record OutOfUse(String reason, Instant since, String by) {}

    public record Entry(
            UUID id,
            String kind,
            String type,
            String title,
            String courseCode,
            Instant startsAt,
            Instant endsAt,
            String label,
            UUID seriesId) {}

    public record RoomWeek(UUID id, String name, int seats, OutOfUse outOfUse, List<Entry> entries) {}

    public record Timetable(
            Ref centre,
            LocalDate weekStart,
            LocalDate weekEnd,
            String weekLabel,
            LocalDate previousWeek,
            LocalDate nextWeek,
            List<RoomWeek> rooms,
            boolean canBook) {}

    public record BookingView(
            UUID id,
            Ref centre,
            Ref room,
            String type,
            String typeLabel,
            UUID courseId,
            String courseCode,
            String title,
            Instant startsAt,
            Instant endsAt,
            String label,
            UUID seriesId,
            String status,
            String cancelReason) {}

    public record Booked(List<BookingView> bookings, String message) {}

    public record Cancelled(int cancelled, String message) {}

    public record RoomState(Ref room, OutOfUse outOfUse, String message) {}

    // ---- issues

    public record IssueIn(String type, String title, String description, UUID roomId, Boolean affectsExams) {}

    public record IssueUpdateIn(String note, String status, String assignedTo) {}

    public record IssueRow(
            UUID id,
            Ref centre,
            String type,
            String typeLabel,
            String title,
            String room,
            boolean affectsExams,
            String status,
            String statusLabel,
            String assignedTo,
            String loggedBy,
            Instant createdAt,
            Instant updatedAt) {}

    public record IssuePage(List<IssueRow> items, int page, int size, long total, Map<String, Long> counts) {}

    public record IssueHistory(
            Instant at,
            String by,
            String byRole,
            String statusFrom,
            String statusTo,
            String assignedTo,
            String note) {}

    public record IssueDetail(IssueRow issue, String description, List<IssueHistory> history, boolean canUpdate) {}
}
