package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One message in a ticket's conversation: to or from the person who raised it, or a staff-only note. */
@Entity
@Table(name = "ticket_messages")
@Getter
@Setter
public class TicketMessage {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID ticketId;
    private boolean internalNote;
    private UUID authorId;
    private String authorName;
    /** "Student", "Centre coordinator · Akure Study Centre", "ODeL office", "Platform team". */
    private String authorRole;
    private String body;
    private Instant createdAt;
}
