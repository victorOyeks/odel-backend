package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Someone who tried to check in and was refused (not on the list), shown to the coordinator (CD-06c). */
@Entity
@Table(name = "check_in_refusals")
@Getter
@Setter
public class CheckInRefusal {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sessionId;
    private UUID studentId;
    private String fullName;
    private String matricNumber;
    private String reason;
    private Instant at;
}
