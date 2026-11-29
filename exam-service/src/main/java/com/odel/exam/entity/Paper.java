package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One candidate's paper: question order and option order (JSON), drawn once. */
@Entity
@Table(name = "papers")
@Getter
@Setter
public class Paper {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID studentId;
    private int variant;
    private int version;
    private String content;
    private String checksum;
    private UUID attemptId;
    private Instant createdAt;
}
