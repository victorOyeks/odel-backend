package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The level a marker chose for one rubric criterion of a submission. */
@Entity
@Table(name = "submission_marks")
@Getter
@Setter
public class SubmissionMark {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID submissionId;
    private UUID criterionId;
    private UUID levelId;
    private BigDecimal marks;
    private String comment;
}
