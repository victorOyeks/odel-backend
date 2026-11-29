package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One written answer to a theory question and its mark (anonymous: the candidate code only). */
@Entity
@Table(name = "theory_answers")
@Getter
@Setter
public class TheoryAnswer {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID submissionId;
    private UUID questionId;
    private String candidateCode;
    private String text;
    private int wordCount;
    private Double marks;
    private String points;
    private String comment;
    private UUID markedBy;
    private String markedByName;
    private Instant markedAt;
}
