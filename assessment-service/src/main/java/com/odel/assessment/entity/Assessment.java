package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A quiz or an assignment of one course in one semester. Quiz fields and assignment fields are null for the other kind. */
@Entity
@Table(name = "assessments")
@Getter
@Setter
public class Assessment {
    public enum Kind { QUIZ, ASSIGNMENT }

    public enum Status { DRAFT, PUBLISHED, CLOSED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private UUID semesterId;
    private UUID sessionId;
    private String sessionName;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private String title;
    private String instructions;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant opensAt;
    /** A quiz's close time; an assignment's due time. */
    private Instant closesAt;
    private BigDecimal weight;
    private BigDecimal totalMarks;
    private Integer timeLimitMinutes;
    private Integer attemptLimit;
    private String showResults;
    private String lateRule;
    private Integer latePenaltyPercent;
    private Instant lateClosesAt;
    private Integer maxFileMb;
    /** Comma-separated file extensions, e.g. "pdf,docx,txt". */
    private String allowedTypes;
    private LocalDate markingDueOn;
    private String briefKey;
    private String briefFileName;
    private Instant shortAnswersDoneAt;
    private Instant publishedAt;
    private Instant closedAt;
    private UUID createdById;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean isQuiz() {
        return kind == Kind.QUIZ;
    }

    public boolean isDraft() {
        return status == Status.DRAFT;
    }
}
