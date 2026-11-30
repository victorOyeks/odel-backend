package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** A routine check of a room's computers (CD-04g): all working, or the seats found faulty. */
@Entity
@Table(name = "room_checks")
@Getter
@Setter
public class RoomCheck {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID roomId;
    private UUID centreId;
    private LocalDate checkedOn;
    private boolean allWorking;
    private String faultySeats;
    private String note;
    private UUID byUserId;
    private String byName;
    private Instant createdAt;

    public List<String> faultySeatList() {
        if (faultySeats == null || faultySeats.isBlank()) return List.of();
        return Arrays.stream(faultySeats.split(",")).filter(s -> !s.isBlank()).toList();
    }
}
