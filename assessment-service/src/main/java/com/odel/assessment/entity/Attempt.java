package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A student's attempt at a quiz. The server decides endsAt; token belongs to the tab or device that has the attempt now. */
@Entity
@Table(name = "attempts")
@Getter
@Setter
public class Attempt {
    public enum Status { IN_PROGRESS, SUBMITTED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private UUID centreId;
    private String centreName;
    private int number;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String token;
    private Instant startedAt;
    private Instant endsAt;
    private Instant submittedAt;
    private boolean autoSubmitted;
    private BigDecimal score;
    private int toMark;

    public boolean inProgress() {
        return status == Status.IN_PROGRESS;
    }
}
