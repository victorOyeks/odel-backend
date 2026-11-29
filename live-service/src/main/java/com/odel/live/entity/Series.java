package com.odel.live.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One or more classes sharing a meeting: a Google Calendar event with its Meet link (weekly = recurring), or a pasted link. */
@Entity
@Table(name = "series")
@Getter
@Setter
public class Series {
    public enum Mode { GOOGLE_MEET, LINK }

    public enum Provider { GOOGLE_MEET, ZOOM, TEAMS, OTHER }

    public enum LinkStatus { READY, FAILED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private UUID semesterId;
    private UUID sessionId;
    private UUID hostUserId;
    private String hostName;
    @Enumerated(EnumType.STRING)
    private Mode mode;
    @Enumerated(EnumType.STRING)
    private Provider linkProvider;
    private String joinUrl;
    private String eventId;
    private String meetingCode;
    /** "spaces/…" when the room was made through the Meet API (from 29 Nov 2026); null for Calendar-made rooms. */
    private String spaceName;
    /** What Google gave the room: OPEN (anyone with the link joins), TRUSTED, RESTRICTED or DEFAULT; null when not known. */
    private String accessType;
    @Enumerated(EnumType.STRING)
    private LinkStatus linkStatus;
    private String linkError;
    private boolean recurring;
    private boolean notifyStudents;
    private UUID createdBy;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;

    /** What Meet's records are looked up by: the room's name, else its meeting code. */
    public String meetingRef() {
        return spaceName != null ? spaceName : meetingCode;
    }

    public boolean ready() {
        return linkStatus == LinkStatus.READY && joinUrl != null;
    }
}
