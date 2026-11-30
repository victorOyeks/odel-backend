package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A short setup code shown on the console for a room: works on any number of computers until it runs out. Only its keyed hash is kept. */
@Entity
@Table(name = "hall_setup_codes")
@Getter
@Setter
public class HallSetupCode {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID roomId;
    private String codeHash;
    private Instant expiresAt;
    private UUID createdBy;
    private String createdByName;
    private int uses;
    private Instant createdAt;
}
