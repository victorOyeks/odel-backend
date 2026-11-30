package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** The parts of a centre's profile kept here (opening hours, power backup, an approved phone); the rest is academic-service's. */
@Entity
@Table(name = "centre_profiles")
@Getter
@Setter
public class CentreProfile {
    @Id
    private UUID centreId;
    @TenantId
    private UUID tenantId;
    private String openingHours;
    private String powerBackup;
    private String phone;
    private Instant updatedAt;
}
