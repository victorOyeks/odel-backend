package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Another quiz attempt given to one student (AB-07b), with her own close time. */
@Entity
@Table(name = "extra_attempts")
@Getter
@Setter
public class ExtraAttempt {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID studentId;
    private int extra;
    private Instant closesAt;
    private String reason;
    private String givenByName;
    private Instant givenAt;
}
