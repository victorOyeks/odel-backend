package com.odel.academic.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** B11: the promotion applied when a session started; undone within 24 hours puts every student back (changes holds before and after). */
@Entity
@Table(name = "promotions")
@Getter
@Setter
public class Promotion {
    public enum Status { APPLIED, UNDONE }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sessionId;
    private UUID fromSessionId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant appliedAt;
    private UUID appliedBy;
    private String appliedByName;
    private Instant undoUntil;
    private Instant undoneAt;
    private String undoneByName;
    /** JSON {"promoted","stayed","graduated"}. */
    private String counts;
    /** JSON [{"studentId","fromLevel","toLevel","fromStatus","toStatus"}]. */
    private String changes;
}
