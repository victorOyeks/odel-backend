package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** Someone follows a thread: they are told about new replies (forum.reply). The email is kept from when they followed. */
@Entity
@Table(name = "forum_follows")
@Getter
@Setter
public class ForumFollow {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID threadId;
    private UUID userId;
    private String name;
    private String email;
    private Instant createdAt;
}
