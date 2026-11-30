package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A level of a rubric criterion ("Full · 4", "Partly · 2", "Missing · 0"). */
@Entity
@Table(name = "rubric_levels")
@Getter
@Setter
public class RubricLevel {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID criterionId;
    private int position;
    private String label;
    private BigDecimal marks;
}
