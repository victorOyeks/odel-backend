package com.odel.live.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Someone Meet or a participant CSV says was in the class, and the student they were matched to. */
@Entity
@Table(name = "participants")
@Getter
@Setter
public class Participant {
    public enum Source { MEET, CSV }

    public enum MatchState { AUTO, MANUAL, UNMATCHED, DISMISSED, HOST }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID classId;
    private String displayName;
    private String email;
    private int minutes;
    private Instant firstJoinedAt;
    private Instant lastLeftAt;
    private String intervals;
    @Enumerated(EnumType.STRING)
    private Source source;
    @Enumerated(EnumType.STRING)
    private MatchState matchState;
    private UUID studentId;
    private String decidedByName;
    private Instant decidedAt;
}
