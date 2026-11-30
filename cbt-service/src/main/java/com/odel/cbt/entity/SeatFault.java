package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One out-of-order spell of a seat's computer: reported (CD-04b or a check, CD-04g) until it is back in service (CD-04d). */
@Entity
@Table(name = "seat_faults")
@Getter
@Setter
public class SeatFault {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID roomId;
    private UUID centreId;
    private String seat;
    private String note;
    private LocalDate backBy;
    private Instant reportedAt;
    private String reportedBy;
    private LocalDate fixedOn;
    private Instant fixedAt;
    private String fixedBy;
    private String fixNote;

    public boolean open() {
        return fixedAt == null;
    }
}
