package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A statement of result and its verification code; an amended statement replaces the one before. */
@Entity
@Table(name = "statements")
@Getter
@Setter
public class Statement {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private String code;
    private UUID studentId;
    private UUID semesterId;
    private int version;
    private BigDecimal gpa;
    private BigDecimal cgpa;
    private Instant issuedAt;
    private Instant replacedAt;
}
