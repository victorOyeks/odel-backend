package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.*;

/** A timetable entry: one exam at one start time, at some centres. */
@Entity
@Table(name = "slots")
@Getter
@Setter
public class ExamSlot {
    public enum Mode { CBT, PAPER }

    public enum Kind { REGULAR, SPECIAL, MAKEUP }

    public enum Status { DRAFT, PUBLISHED, CANCELLED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private String examTitle;
    @Enumerated(EnumType.STRING)
    private Mode mode;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private UUID semesterId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private UUID parentSlotId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private Instant startsAt;
    private Instant endsAt;
    private int durationMinutes;
    private String centreIds;
    private Instant publishedAt;
    private String publishedByName;
    private Instant cancelledAt;
    private String cancelMessage;
    private UUID createdBy;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean cbt() {
        return mode == Mode.CBT;
    }

    public boolean live() {
        return status != Status.CANCELLED;
    }

    public List<UUID> centreIdList() {
        if (centreIds == null || centreIds.isBlank()) return List.of();
        return Arrays.stream(centreIds.split(",")).filter(s -> !s.isBlank()).map(UUID::fromString).toList();
    }

    public void setCentreIdList(Collection<UUID> ids) {
        centreIds = ids == null ? null : String.join(",", ids.stream().map(UUID::toString).distinct().toList());
    }
}
