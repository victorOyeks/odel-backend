package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A change to a saved register, with the reason (CD-05d). */
@Entity
@Table(name = "attendance_corrections")
@Getter
@Setter
public class AttendanceCorrection {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sessionId;
    private UUID studentId;
    private String fullName;
    private String fromMark;
    private String toMark;
    private String reason;
    private String byName;
    private Instant at;
}
