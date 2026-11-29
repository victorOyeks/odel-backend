package com.odel.live.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A lecturer's Google connection: the refresh token (and the current access token) sealed with TokenBox. */
@Entity
@Table(name = "google_accounts")
@Getter
@Setter
public class GoogleAccount {
    public enum Status { CONNECTED, NEEDS_RECONNECT }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID userId;
    private String email;
    private String refreshToken;
    private String accessToken;
    private Instant accessExpiresAt;
    private String scopes;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant connectedAt;
    private String lastError;
    private Instant reconnectToldAt;
    private Instant updatedAt;
}
