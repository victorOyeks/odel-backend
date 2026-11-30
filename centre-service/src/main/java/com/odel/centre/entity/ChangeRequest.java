package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A coordinator's request to change the centre profile (CD-07b/c), approved or declined by the ODeL office (backlog D7 B17). */
@Entity
@Table(name = "change_requests")
@Getter
@Setter
public class ChangeRequest {
    public enum Field { OPENING_HOURS, PHONE, POWER_BACKUP }

    public enum Status { PENDING, APPROVED, DECLINED, WITHDRAWN }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private String centreName;
    @Enumerated(EnumType.STRING)
    private Field field;
    private String currentValue;
    private String proposed;
    private String reason;
    @Enumerated(EnumType.STRING)
    private Status status;
    private UUID requestedById;
    private String requestedByName;
    private Instant requestedAt;
    private String decidedByName;
    private Instant decidedAt;
    private String declineReason;
}
