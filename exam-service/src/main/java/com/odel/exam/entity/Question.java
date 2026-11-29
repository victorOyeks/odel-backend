package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A question in a bank. Options and the marking guide are JSON text. */
@Entity
@Table(name = "questions")
@Getter
@Setter
public class Question {
    public enum Type { SINGLE, MULTIPLE, TRUE_FALSE, THEORY }

    public enum Difficulty { EASY, MEDIUM, HARD }

    public enum Status { AWAITING_REVIEW, APPROVED, RETURNED, RETIRED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID bankId;
    private int number;
    private int version;
    @Enumerated(EnumType.STRING)
    private Type type;
    private String text;
    private String normText;
    private String options;
    private int nextOption;
    private double marks;
    private UUID topicId;
    @Enumerated(EnumType.STRING)
    private Difficulty difficulty;
    private String markingGuide;
    private String guideNote;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String reviewComment;
    private String reviewedByName;
    private Instant reviewedAt;
    private UUID authorId;
    private String authorName;
    private int usedInExams;
    private Instant createdAt;
    private Instant updatedAt;
}
