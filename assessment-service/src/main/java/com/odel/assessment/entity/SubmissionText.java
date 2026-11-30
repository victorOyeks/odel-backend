package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The text read from an upload, kept to show matching passages. */
@Entity
@Table(name = "submission_texts")
@Getter
@Setter
public class SubmissionText {
    @Id
    private UUID submissionId;
    @TenantId
    private UUID tenantId;
    private String body;
}
