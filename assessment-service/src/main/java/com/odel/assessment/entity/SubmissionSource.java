package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One of the submissions an upload matched, with how much of the upload it covers. */
@Entity
@Table(name = "submission_sources")
@Getter
@Setter
public class SubmissionSource {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID submissionId;
    private UUID sourceSubmissionId;
    private String label;
    private String sessionName;
    private int percent;
    private int position;
}
