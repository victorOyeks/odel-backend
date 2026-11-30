package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One person a message went to, with the email's id in notification-service (its delivery status is read from there). */
@Entity
@Table(name = "message_recipients")
@Getter
@Setter
public class MessageRecipient {
    public enum Kind { STUDENT, STAFF }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID messageId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private UUID personId;
    private UUID userId;
    private String name;
    private String matricNumber;
    private String roleLabel;
    private boolean copy;
    private String email;
    private UUID emailMessageId;
}
