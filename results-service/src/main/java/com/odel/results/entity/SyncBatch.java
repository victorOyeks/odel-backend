package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One hand-over to the university portal: a publication, a release or a change. */
@Entity
@Table(name = "sync_batches")
@Getter
@Setter
public class SyncBatch {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID semesterId;
    private String kind;
    private String mode;
    private String label;
    private Instant createdAt;
}
