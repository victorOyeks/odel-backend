package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One question bank per course, kept across sessions. */
@Entity
@Table(name = "banks")
@Getter
@Setter
public class Bank {
    public enum Status { OPEN, LOCKED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int version;
    private boolean reviewRequired;
    private int nextNumber;
    private Instant lockedAt;
    private String lockedByName;
    private LocalDate lockedUntil;
    private UUID createdBy;
    private String createdByName;
    private Instant createdAt;
    private String changedByName;
    private Instant changedAt;
}
