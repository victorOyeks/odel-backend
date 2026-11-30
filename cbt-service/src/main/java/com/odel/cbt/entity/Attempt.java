package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A candidate's CBT exam in the hall: the paper as served, the token (hash), sync progress, the clock's pauses and the hand-over. */
@Entity
@Table(name = "attempts")
@Getter
@Setter
public class Attempt {
    public enum Status { IN_PROGRESS, AWAITING_SYNC, SUBMITTED }

    public enum SubmitKind { ONLINE, TIME_UP, ENDED_BY_STAFF, LATE_SYNC, INCOMPLETE_SYNC }

    public enum Handover { NONE, PENDING, DONE }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID candidateId;
    private UUID slotId;
    private UUID sittingId;
    private UUID examId;
    private UUID studentId;
    private String tokenHash;
    private Instant tokenIssuedAt;
    private String deviceId;
    /** The set-up hall computer she last signed in on. */
    private UUID computerId;
    private String paperId;
    private String paperVersion;
    private String paperChecksum;
    private String paperJson;
    private String questionIds;
    private int questions;
    private String receiptCode;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant firstSignInAt;
    private int signIns;
    private Instant lastContactAt;
    private int clientLastSeq;
    private int ackedThrough;
    private int events;
    private int answered;
    private Instant pausedAt;
    private int pausedSeconds;
    private int autoPauseSeconds;
    private Integer finalSeq;
    private Instant endedAt;
    private Instant submittedAt;
    @Enumerated(EnumType.STRING)
    private SubmitKind submitKind;
    private boolean syncedLate;
    @Enumerated(EnumType.STRING)
    private Handover handoverStatus;
    private int handoverTries;
    private String handoverError;
    private Instant handedOverAt;
    private Instant receiptSentAt;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean submitted() {
        return status == Status.SUBMITTED;
    }
}
