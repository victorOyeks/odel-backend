package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A question in a course's bank. options and acceptedAnswers are kept one per line. answer: the right option's index for MCQ ("0" is
 * the first), "true" or "false" for TRUE_FALSE.
 */
@Entity
@Table(name = "questions")
@Getter
@Setter
public class Question {
    public enum Type { MCQ, TRUE_FALSE, FILL_IN, SHORT_ANSWER }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    @Enumerated(EnumType.STRING)
    private Type type;
    private String text;
    private String options;
    private String answer;
    private String acceptedAnswers;
    private String modelAnswer;
    private BigDecimal marks;
    private String topic;
    private boolean deleted;
    private UUID createdById;
    private Instant createdAt;
    private Instant updatedAt;
}
