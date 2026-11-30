package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One saved answer of an attempt; awarded is set by auto-marking or, for a short answer, by a marker. */
@Entity
@Table(name = "attempt_answers")
@Getter
@Setter
public class AttemptAnswer {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID attemptId;
    private UUID assessmentId;
    private UUID questionId;
    private String answer;
    private Instant savedAt;
    private BigDecimal awarded;
    private Boolean rightAnswer;
    private String feedback;
    private String markedByName;
    private Instant markedAt;
}
