package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Something that happened in a sitting (power cut, a computer fault, a move, extra time…), as the console logs it. */
@Entity
@Table(name = "incidents")
@Getter
@Setter
public class Incident {
    public enum Kind { POWER_CUT, COMPUTER_FAULT, LATE_ARRIVAL, MALPRACTICE, ILLNESS, OTHER, MOVED, EXTRA_TIME, PAUSED, RESUMED, ENDED_CANDIDATE }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sittingId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private String seat;
    private UUID candidateId;
    private String candidateName;
    private String note;
    private Instant at;
    private UUID byUser;
    private String byName;
}
