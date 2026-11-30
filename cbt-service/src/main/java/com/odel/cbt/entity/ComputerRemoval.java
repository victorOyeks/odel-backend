package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/**
 * An attempt stopped by removing the computer it was written on (owner decision of 30 Nov 2026), keyed by the token that computer still
 * holds (its SHA-256). Changes that computer made before {@code removedAt} are still accepted when it sends them; later ones are refused.
 * {@code seqAtRemoval}: the attempt's highest stored seq at the removal (her next computer numbers above it).
 */
@Entity
@Table(name = "computer_removals")
@Getter
@Setter
public class ComputerRemoval {
    @Id
    private String tokenHash;
    @TenantId
    private UUID tenantId;
    private UUID attemptId;
    private UUID computerId;
    private Instant removedAt;
    private int seqAtRemoval;
}
