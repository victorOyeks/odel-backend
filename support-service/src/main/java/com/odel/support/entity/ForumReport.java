package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Someone reported a post; it waits in the moderators' queue (FM-01) until hidden, dismissed or the author is warned. */
@Entity
@Table(name = "forum_reports")
@Getter
@Setter
public class ForumReport {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    public enum Status { OPEN, DONE }

    private UUID forumId;
    private UUID postId;
    private UUID reporterId;
    private String reporterName;
    private String reason;
    @Enumerated(EnumType.STRING)
    private Status status;
    /** HIDDEN, DISMISSED or WARNED once decided. */
    private String outcome;
    private String decidedBy;
    private Instant decidedAt;
    private Instant createdAt;
}
