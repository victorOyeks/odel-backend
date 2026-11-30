package com.odel.centre.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Requests to centre-service (docs/api-b7-centres.md). Responses are built as maps in the services, field by field. */
public final class CentreDtos {
    private CentreDtos() {}

    // ---- sessions (CD-05b, CD-05c)
    public record SessionIn(String kind, UUID courseId, String title, UUID roomId, LocalDate date, String startTime, String endTime,
                            String facilitator, Integer lateAfterMinutes, Boolean tellStudents) {}

    public record CancelIn(String reason, Boolean tellStudents) {}

    // ---- attendance (CD-06, CD-06b, CD-06d, CD-05d)
    public record MarkIn(UUID studentId, String mark, Boolean scriptCollected) {}

    public record SaveIn(List<MarkIn> marks, String notMarked) {}

    public record OfflineMark(UUID studentId, String mark, Instant markedAt, Boolean scriptCollected) {}

    public record OfflineIn(UUID batchId, List<OfflineMark> marks, Boolean save) {}

    public record CorrectionIn(UUID studentId, String mark, String reason) {}

    // ---- check-in (CD-06c, CI-02)
    public record CheckInOpenIn(Integer lateAfterMinutes) {}

    public record CheckInIn(String token, String code) {}

    // ---- notes, profile (CD-03b, CD-07b)
    public record NoteIn(String body) {}

    public record ChangeRequestIn(String field, String proposed, String reason) {}

    public record DeclineIn(String reason) {}

    // ---- messages (CD-08, CD-08b, DR-05)
    public record Filter(String q, UUID programmeId, Integer level, String registration, String fee, String activity) {}

    public record Recipients(List<UUID> studentIds, Filter filter) {}

    public record StudentMessageIn(Recipients to, String subject, String body) {}

    public record StaffMessageIn(String to, UUID courseId, UUID centreId, Boolean copyHod, String subject, String body) {}

    // ---- dev
    public record ShiftIn(Integer minutes) {}
}
