package com.odel.exam.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A webcam photo taken during an online sitting: the file in storage, its size, when it was taken and when it is deleted. */
@Entity
@Table(name = "proctor_snapshots")
@Getter
@Setter
public class ProctorSnapshot {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sittingId;
    private UUID examId;
    private String fileKey;
    private long sizeBytes;
    private Instant takenAt;
    private Instant receivedAt;
    private Instant deleteAfter;
    private Instant deletedAt;
}
