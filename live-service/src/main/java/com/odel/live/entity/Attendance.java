package com.odel.live.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A registered student's attendance at one class: from Meet or a CSV (autoStatus), and as it stands after any correction (status). */
@Entity
@Table(name = "attendance")
@Getter
@Setter
public class Attendance {
    public enum Status { PRESENT, ABSENT }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID classId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private UUID centreId;
    private String centreName;
    private int minutes;
    private Instant firstJoinedAt;
    private Instant lastLeftAt;
    private boolean late;
    @Enumerated(EnumType.STRING)
    private Status autoStatus;
    @Enumerated(EnumType.STRING)
    private Status status;
    private UUID changedBy;
    private String changedByName;
    private String changeReason;
    private Instant changedAt;

    public boolean changed() {
        return changedAt != null;
    }
}
