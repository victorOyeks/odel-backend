package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A question placed in a quiz, in order. */
@Entity
@Table(name = "quiz_questions")
@Getter
@Setter
public class QuizQuestion {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID questionId;
    private int position;
}
