package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/**
 * A computer set up for one exam room (owner decision of 30 Nov 2026): it holds a long random secret in the browser and sends it as
 * X-Cbt-Computer; only the secret's SHA-256 is kept. Sign-in works only on a computer set up for that room and not removed or run out.
 */
@Entity
@Table(name = "hall_computers")
@Getter
@Setter
public class HallComputer {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID roomId;
    private UUID centreId;
    private String secretHash;
    private String label;
    private UUID setupCodeId;
    private Instant enrolledAt;
    private Instant expiresAt;
    private Instant lastSeenAt;
    private Instant removedAt;
    private String removedByName;
    private String removedReason;

    public boolean removed() {
        return removedAt != null;
    }

    public boolean expired(Instant now) {
        return !now.isBefore(expiresAt);
    }
}
