package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A student's upload for an assignment (one per student; uploading again replaces it) with its mark and originality result. */
@Entity
@Table(name = "submissions")
@Getter
@Setter
public class Submission {
    public enum Status { SUBMITTED, MARKED, RELEASED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID assessmentId;
    private UUID courseId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private UUID centreId;
    private String centreName;
    private String fileKey;
    private String fileName;
    private long sizeBytes;
    private int version;
    private String receiptCode;
    private Instant submittedAt;
    private boolean late;
    @Enumerated(EnumType.STRING)
    private Status status;
    private BigDecimal mark;
    private BigDecimal penalty;
    private BigDecimal finalMark;
    private String feedback;
    private UUID markedById;
    private String markedByName;
    private Instant markedAt;
    private Instant releasedAt;
    /** PENDING, DONE, NO_TEXT or FAILED. */
    private String originalityStatus;
    private Integer similarityPercent;
    private boolean flagged;
    /** CLEARED or HELD (the lecturer's decision on a flagged upload). */
    private String originalityDecision;
    private String originalityNote;
    private Instant checkedAt;

    /** Flagged and not cleared: its mark waits at release. */
    public boolean onHold() {
        return flagged && !"CLEARED".equals(originalityDecision);
    }
}
