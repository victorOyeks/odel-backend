package com.odel.results.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A student's transcript request (TR-01) and what the Registry did with it (RX-01, RX-02): checked, held, rejected or signed. */
@Entity
@Table(name = "transcript_requests")
@Getter
@Setter
public class TranscriptRequest {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private int seq;
    private String number;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private String programme;
    private String type;
    private String delivery;
    private String receiverName;
    private String receiverEmail;
    private String address;
    private String purpose;
    private int fee;
    private String status;
    private String holdReason;
    private String holdMessage;
    private Instant heldAt;
    private String heldByName;
    private String code;
    private BigDecimal cgpa;
    private String covers;
    private Instant signedAt;
    private String signedByName;
    private String rejectedReason;
    private Instant rejectedAt;
    private String rejectedByName;
    private Instant createdAt;
    private Instant updatedAt;
}
