package com.odel.academic.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "centres")
@Getter
@Setter
public class Centre {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private String name;
    private String code;
    private String address;
    private String state;
    private String phone;
    /** B5: CBT sittings may be held in this centre's rooms. */
    private boolean runsCbt;
    private Instant createdAt;
    private Instant updatedAt;
}
