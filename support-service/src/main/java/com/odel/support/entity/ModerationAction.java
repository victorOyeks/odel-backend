package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A moderator hid, restored or warned about a post (FM-04 conduct reports). */
@Entity
@Table(name = "forum_moderation")
@Getter
@Setter
public class ModerationAction {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID forumId;
    private String courseCode;
    private UUID postId;
    private UUID authorId;
    private String authorName;
    /** HIDDEN, RESTORED or WARNED. */
    private String action;
    private String reason;
    private String byName;
    private Instant createdAt;
}
