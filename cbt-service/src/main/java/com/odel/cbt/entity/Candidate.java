package com.odel.cbt.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A student booked for a slot at a centre: eligibility, seat, slip (its code only as a keyed hash) and attendance. */
@Entity
@Table(name = "candidates")
@Getter
@Setter
public class Candidate {
    public enum Status { BOOKED, MOVED, WITHDRAWN }

    public enum Eligibility { ELIGIBLE, NOT_PAID, NOT_REGISTERED }

    public enum Attendance { NONE, PRESENT, ABSENT }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID slotId;
    private UUID centreId;
    private String centreCode;
    private String centreName;
    private UUID homeCentreId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private String firstName;
    private String email;
    private UUID sittingId;
    private String seat;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Enumerated(EnumType.STRING)
    private Eligibility eligibility;
    private Instant eligibilityCheckedAt;
    private String slipHash;
    private int slipIssue;
    private Instant slipIssuedAt;
    private Instant slipSentAt;
    private String slipSeatSent;
    @Enumerated(EnumType.STRING)
    private Attendance attendance;
    private String absenceReason;
    private String absenceNote;
    private UUID movedToCandidateId;
    private UUID movedFromCandidateId;
    private int extraMinutes;
    private String note;
    private Instant toldPublishedAt;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean booked() {
        return status == Status.BOOKED;
    }

    public boolean eligible() {
        return eligibility == Eligibility.ELIGIBLE;
    }

    public boolean seated() {
        return sittingId != null && seat != null;
    }
}
