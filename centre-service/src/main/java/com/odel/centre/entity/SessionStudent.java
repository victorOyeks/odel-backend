package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A student on a session's list, with her mark. */
@Entity
@Table(name = "session_students")
@Getter
@Setter
public class SessionStudent {
    public enum Mark { PRESENT, LATE, ABSENT }

    public enum Source { TICK, QR, CODE, OFFLINE, CORRECTION }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sessionId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    @Enumerated(EnumType.STRING)
    private Mark mark;
    @Enumerated(EnumType.STRING)
    private Source source;
    private Instant markedAt;
    private String markedBy;
    private boolean scriptCollected;
}
