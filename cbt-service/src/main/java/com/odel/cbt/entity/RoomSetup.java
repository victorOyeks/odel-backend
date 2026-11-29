package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.*;

/** A room's hall link key (opened on every computer of the room) and its out-of-order seats. */
@Entity
@Table(name = "room_setups")
@Getter
@Setter
public class RoomSetup {
    @Id
    private UUID roomId;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private String hallKey;
    private String outOfOrder;
    private String note;
    private Instant updatedAt;

    public Set<String> outOfOrderSeats() {
        if (outOfOrder == null || outOfOrder.isBlank()) return new TreeSet<>();
        return new TreeSet<>(Arrays.stream(outOfOrder.split(",")).filter(s -> !s.isBlank()).toList());
    }

    public void setOutOfOrderSeats(Collection<String> seats) {
        outOfOrder = seats == null || seats.isEmpty() ? null : String.join(",", new TreeSet<>(seats));
    }
}
