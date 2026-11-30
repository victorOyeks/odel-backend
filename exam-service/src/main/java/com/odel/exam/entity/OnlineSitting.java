package com.odel.exam.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One student's sitting of an online proctored exam: the check, consent, the answers as she goes, warnings and the review. */
@Entity
@Table(name = "online_sittings")
@Getter
@Setter
public class OnlineSitting {
    public enum Status { CHECKING, IN_PROGRESS, SUBMITTED }

    public enum Review { NONE, PENDING, CLEARED, REFERRED }

    public enum Outcome { CLEARED, MARK_ZERO }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private String centreName;
    @Enumerated(EnumType.STRING)
    private Status status;
    private boolean cameraOk;
    private String browser;
    private boolean browserOk;
    private Integer screenWidth;
    private Integer screenHeight;
    private Instant checkedAt;
    private Instant consentAt;
    private String deviceId;
    private UUID paperId;
    private Instant startedAt;
    private Instant endsAt;
    private Instant submittedAt;
    private String submitReason;
    private String answers;
    private Instant answersSavedAt;
    private int warnings;
    private int tabSwitches;
    private int otherDevices;
    private int snapshots;
    private Instant lastSnapshotAt;
    private String flags;
    private int flagCount;
    @Enumerated(EnumType.STRING)
    private Review review;
    private String reviewNote;
    private String reviewedByName;
    private Instant reviewedAt;
    @Enumerated(EnumType.STRING)
    private Outcome outcome;
    private String outcomeNote;
    private String outcomeByName;
    private Instant outcomeAt;
    private Instant createdAt;
    private Instant updatedAt;

    /** The result waits while a flagged sitting is not reviewed yet, and while a referred one has no panel outcome. */
    public boolean holdsResult() {
        if (review == Review.PENDING) {
            return true;
        }
        return review == Review.REFERRED && outcome == null;
    }
}
