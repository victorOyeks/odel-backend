package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A semester's approved results released to students, now or at a set time. */
@Entity
@Table(name = "publications")
@Getter
@Setter
public class Publication {
    public enum Status { SCHEDULED, DONE, CANCELLED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID semesterId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant scheduledFor;
    private Instant publishedAt;
    private UUID byId;
    private String byName;
    private int released;
    private int held;
    private int sheets;
    private Instant createdAt;
}
