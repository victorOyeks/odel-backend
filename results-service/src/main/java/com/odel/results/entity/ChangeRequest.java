package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A score change after submission: the HOD approves, the director signs off, then it applies at once; Senate notes it later. */
@Entity
@Table(name = "change_requests")
@Getter
@Setter
public class ChangeRequest {
    public enum Status { WAITING_HOD, WAITING_DIRECTOR, APPLIED, DECLINED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sheetId;
    private UUID semesterId;
    private UUID studentId;
    private String part;
    private BigDecimal oldScore;
    private BigDecimal newScore;
    private Integer oldTotal;
    private Integer newTotal;
    private String oldGrade;
    private String newGrade;
    private Integer oldPoint;
    private Integer newPoint;
    private String reason;
    private String evidence;
    private String evidenceKey;
    @Enumerated(EnumType.STRING)
    private Status status;
    private UUID requestedBy;
    private String requestedByName;
    private Instant requestedAt;
    private String hodByName;
    private Instant hodAt;
    private String directorByName;
    private Instant directorAt;
    private String declinedByName;
    private Instant declinedAt;
    private String declinedStep;
    private String declineReason;
    private BigDecimal gpaBefore;
    private BigDecimal gpaAfter;
    private BigDecimal cgpaBefore;
    private BigDecimal cgpaAfter;
    private Instant senateNotedAt;
    private String senateMinuteRef;
}
