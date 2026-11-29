package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One course in one semester: the lecturer's score sheet and where it is in the approval chain. */
@Entity
@Table(name = "sheets")
@Getter
@Setter
public class Sheet {
    public enum Status { DRAFT, SUBMITTED, RETURNED, APPROVED, PUBLISHED }

    public enum CaSource { TYPED, UPLOADED, COURSEWORK }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private int units;
    private int level;
    private UUID semesterId;
    private UUID sessionId;
    private String sessionName;
    private int semesterNumber;
    private UUID departmentId;
    private UUID facultyId;
    private UUID lecturerId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int step;
    @Enumerated(EnumType.STRING)
    private CaSource caSource;
    /** Programme id → the grading rules, frozen at submission (JSON). */
    private String rules;
    private Instant submittedAt;
    private Instant approvedAt;
    private Instant publishedAt;
    private UUID publicationId;
    private Instant refreshedAt;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean editable() { return status == Status.DRAFT || status == Status.RETURNED; }
}
