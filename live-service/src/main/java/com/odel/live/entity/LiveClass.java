package com.odel.live.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One live class on one date, with its reminders, move or cancellation, attendance and recording state. */
@Entity
@Table(name = "classes")
@Getter
@Setter
public class LiveClass {
    public enum Status { SCHEDULED, CANCELLED }

    public enum AttendanceStatus { NONE, COLLECTING, READY, NOT_AVAILABLE }

    public enum AttendanceSource { MEET, CSV }

    public enum RecordingStatus { NONE, WAITING, COPYING, PREPARING, PUBLISHED, HIDDEN, NOT_FOUND, NOT_RECORDED, FAILED, MANUAL }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID seriesId;
    private int number;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private UUID semesterId;
    private UUID hostUserId;
    private String title;
    private String note;
    private Instant startsAt;
    private Instant endsAt;
    private int durationMinutes;
    private Instant originalStartsAt;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant cancelledAt;
    private String cancelledByName;
    private String cancelMessage;
    private Instant movedFrom;
    private Instant movedAt;
    private String moveMessage;
    private Integer toldCount;
    private Instant toldAt;
    private Instant reminderDayAt;
    private boolean reminderDaySkipped;
    private Instant reminderSoonAt;
    private boolean reminderSoonSkipped;
    @Enumerated(EnumType.STRING)
    private AttendanceStatus attendanceStatus;
    @Enumerated(EnumType.STRING)
    private AttendanceSource attendanceSource;
    private Instant attendanceCheckedAt;
    private Instant attendanceAt;
    @Enumerated(EnumType.STRING)
    private RecordingStatus recordingStatus;
    private int recordingChecks;
    private Instant recordingCheckedAt;
    private int recordingAttempts;
    private String recordingFileId;
    private UUID recordingItemId;
    private UUID recordingOfferingId;
    private Integer recordingWeekNumber;
    private Integer recordingDurationSeconds;
    private Long recordingSizeBytes;
    private String recordingError;
    private Instant recordingPublishedAt;
    private String recordingChangedByName;
    private Instant recordingChangedAt;
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private int version;

    public boolean cancelled() {
        return status == Status.CANCELLED;
    }

    public boolean ended(Instant now) {
        return !now.isBefore(endsAt);
    }
}
