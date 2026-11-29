package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One result sent to the university portal, with every attempt in its log. */
@Entity
@Table(name = "sync_records")
@Getter
@Setter
public class SyncRecord {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID batchId;
    private UUID studentId;
    private UUID sheetId;
    private String matricNumber;
    private String fullName;
    private String courseCode;
    private String status;
    private String reason;
    private String fix;
    private int attempts;
    private String log;
    private Instant lastAttemptAt;
    private Instant acceptedAt;
}
