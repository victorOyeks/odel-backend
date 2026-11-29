package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A checked question file and its row report (rows as JSON). */
@Entity
@Table(name = "question_imports")
@Getter
@Setter
public class QuestionImport {
    public enum Status { CHECKED, ADDED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID bankId;
    private String fileName;
    private String fileKey;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(name = "rows")
    private String rows;
    private int added;
    private Instant checkedAt;
    private String checkedByName;
    private Instant addedAt;
}
