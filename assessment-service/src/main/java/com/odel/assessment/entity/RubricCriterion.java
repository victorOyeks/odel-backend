package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One line of an assignment's rubric; its maximum is its highest level. */
@Entity
@Table(name = "rubric_criteria")
@Getter
@Setter
public class RubricCriterion {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private int position;
    private String title;
    private BigDecimal maxMarks;
}
