package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.*;

/** One room at one centre for one slot: what the exam-day console runs. */
@Entity
@Table(name = "sittings")
@Getter
@Setter
public class Sitting {
    public enum Status { SCHEDULED, RUNNING, PAUSED, ENDED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID slotId;
    private UUID centreId;
    private String centreCode;
    private String centreName;
    private UUID roomId;
    private String roomName;
    private String roomLetter;
    private int workingSeats;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant startedAt;
    private String startedByName;
    private Instant pausedAt;
    private int pausedSeconds;
    private String pauseReason;
    private int extraMinutes;
    private Instant endedAt;
    private String endedByName;
    private String endReason;
    private boolean autoEnded;
    private Instant seatsConfirmedAt;
    private String invigilatorIds;
    private String scriptsTo;
    private Instant reportSentAt;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean started() {
        return startedAt != null;
    }

    public boolean ended() {
        return status == Status.ENDED;
    }

    public List<UUID> invigilators() {
        if (invigilatorIds == null || invigilatorIds.isBlank()) return List.of();
        return Arrays.stream(invigilatorIds.split(",")).filter(s -> !s.isBlank()).map(UUID::fromString).toList();
    }

    public void setInvigilators(Collection<UUID> ids) {
        invigilatorIds = ids == null || ids.isEmpty() ? null : String.join(",", ids.stream().map(UUID::toString).distinct().toList());
    }
}
