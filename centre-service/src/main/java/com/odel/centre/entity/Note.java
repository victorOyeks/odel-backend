package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A centre note on a student (CD-03b): seen by the centre's staff and the ODeL office, never by the student. */
@Entity
@Table(name = "notes")
@Getter
@Setter
public class Note {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private UUID studentId;
    private String body;
    private UUID byUserId;
    private String byName;
    private Instant createdAt;
}
