package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A candidate's final answers as cbt-service handed them over, with the objective marks. */
@Entity
@Table(name = "submissions")
@Getter
@Setter
public class Submission {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID studentId;
    private UUID paperId;
    private UUID attemptId;
    private String answers;
    private String answersHash;
    private int answerCount;
    private Instant submittedAt;
    private Instant receivedAt;
    private Instant revisedAt;
    private boolean late;
    private String reason;
    private double objectiveScore;
    private double objectiveMax;
    private int theoryAnswered;
    private String candidateCode;
}
