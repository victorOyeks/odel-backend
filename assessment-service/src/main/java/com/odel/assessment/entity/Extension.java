package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** More time for one student on an assignment: asked by the student, or granted by the lecturer. */
@Entity
@Table(name = "extensions")
@Getter
@Setter
public class Extension {
    public enum Status { REQUESTED, APPROVED, DECLINED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private String reason;
    private LocalDate askedFor;
    private Instant askedAt;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant newDueAt;
    private String decidedByName;
    private Instant decidedAt;
    private String note;
}
