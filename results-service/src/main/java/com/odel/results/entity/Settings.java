package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The university's approval chain (steps in order). */
@Entity
@Table(name = "settings")
@Getter
@Setter
public class Settings {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private String steps;
    private Instant updatedAt;
    private String updatedByName;
}
