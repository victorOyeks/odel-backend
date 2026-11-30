package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A post in a thread: the opening post or a reply. A hidden post is never shown to students. */
@Entity
@Table(name = "forum_posts")
@Getter
@Setter
public class ForumPost {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID forumId;
    private UUID threadId;
    private boolean opening;
    private String body;
    private UUID authorId;
    private String authorName;
    private String authorRole;
    private String authorEmail;
    private boolean hidden;
    private String hiddenReason;
    private String hiddenByName;
    private Instant hiddenAt;
    private Instant createdAt;
}
