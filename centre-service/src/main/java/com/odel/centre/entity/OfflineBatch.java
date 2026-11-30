package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A batch of marks made offline and sent later (CD-06b): kept so the same batch sent again changes nothing. */
@Entity
@Table(name = "offline_batches")
@Getter
@Setter
public class OfflineBatch {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID batchId;
    private UUID sessionId;
    private int applied;
    private int ignored;
    private Instant receivedAt;
}
