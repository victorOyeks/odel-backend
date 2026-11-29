package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One student's exam result for a course (B6 reads it). */
@Entity
@Table(name = "results")
@Getter
@Setter
public class Result {
    public enum Source { CBT, PAPER }

    public enum Status { SCORED, ABSENT, INCOMPLETE, AWAITING_THEORY }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID courseId;
    private String courseCode;
    private UUID semesterId;
    private UUID studentId;
    private String matricNumber;
    private String fullName;
    private String centreName;
    @Enumerated(EnumType.STRING)
    private Source source;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Double objective;
    private Double theory;
    private Double score;
    private double maxScore;
    @Column(name = "final")
    private boolean finalResult;
    private Instant updatedAt;
}
