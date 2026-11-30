package com.odel.exam.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Something that happened in an online sitting (check, consent, start, a tab switch, a copy, another device, a warning, the review). */
@Entity
@Table(name = "proctor_events")
@Getter
@Setter
public class ProctorEvent {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sittingId;
    private String kind;
    private String detail;
    private Instant at;
}
