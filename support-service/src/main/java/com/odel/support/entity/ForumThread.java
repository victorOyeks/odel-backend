package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A thread in a course forum; its opening post is the first ForumPost. */
@Entity
@Table(name = "forum_threads")
@Getter
@Setter
public class ForumThread {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID forumId;
    private String title;
    private UUID authorId;
    private String authorName;
    private String authorRole;
    private Integer week;
    private boolean pinned;
    private boolean locked;
    /** True when a moderator hid the opening post: students no longer see the thread. */
    private boolean hidden;
    private int replyCount;
    private Instant lastPostAt;
    private Instant createdAt;
}
