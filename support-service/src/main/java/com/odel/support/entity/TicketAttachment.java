package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A file attached to a ticket message (uploaded by the browser straight to storage). */
@Entity
@Table(name = "ticket_attachments")
@Getter
@Setter
public class TicketAttachment {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID ticketId;
    private UUID messageId;
    private String fileName;
    private String storageKey;
    private long sizeBytes;
    private Instant createdAt;
}
