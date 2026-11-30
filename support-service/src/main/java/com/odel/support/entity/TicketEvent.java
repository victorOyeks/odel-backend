package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One line of a ticket's history: raised, moved up, sent back, asked, fixed, closed, reopened... */
@Entity
@Table(name = "ticket_events")
@Getter
@Setter
public class TicketEvent {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID ticketId;
    private String action;
    private String label;
    private String byName;
    private String note;
    private Instant createdAt;
}
