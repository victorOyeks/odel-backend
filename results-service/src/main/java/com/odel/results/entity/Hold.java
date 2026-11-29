package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A student's results for a semester kept back: a conduct case or the university's request (never fees). */
@Entity
@Table(name = "holds")
@Getter
@Setter
public class Hold {
    public enum Reason { CONDUCT, UNIVERSITY }

    public enum Status { ACTIVE, RELEASED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID studentId;
    private UUID semesterId;
    @Enumerated(EnumType.STRING)
    private Reason reason;
    private String note;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String createdByName;
    private Instant createdAt;
    private String releasedByName;
    private Instant releasedAt;
}
