package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** An in-person session at a study centre: a tutorial (or revision class) or a paper-exam sitting, for one course, in a room. */
@Entity
@Table(name = "sessions")
@Getter
@Setter
public class CentreSession {
    public enum Kind { TUTORIAL, PAPER_EXAM }

    public enum Status { SCHEDULED, CANCELLED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private String centreName;
    private UUID semesterId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private String title;
    private UUID roomId;
    private String roomName;
    private Instant startsAt;
    private Instant endsAt;
    private String facilitator;
    private int lateAfterMinutes;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String cancelReason;
    private boolean checkInOpen;
    private Instant checkInOpenedAt;
    private Instant checkInClosedAt;
    private String qrKey;
    private Instant savedAt;
    private String savedBy;
    private UUID createdById;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean cancelled() {
        return status == Status.CANCELLED;
    }

    public boolean ended(Instant now) {
        return !now.isBefore(endsAt);
    }

    /** Check-in counts as open only until the session ends (it closes by itself then). */
    public boolean checkInOpenAt(Instant now) {
        return checkInOpen && !cancelled() && !ended(now);
    }

    public boolean saved() {
        return savedAt != null;
    }

    public String displayTitle() {
        if (title != null && !title.isBlank()) return title;
        return courseCode + (kind == Kind.PAPER_EXAM ? " paper exam" : " tutorial");
    }
}
