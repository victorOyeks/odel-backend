package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A facilitator's message to his group (FG-04). The message, its recipients and delivery are kept by centre-service. */
@Entity
@Table(name = "group_messages")
@Getter
@Setter
public class GroupMessage {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreMessageId;
    private UUID courseId;
    private String courseCode;
    private UUID centreId;
    private String centreName;
    private String subject;
    private String audience;
    private int recipientCount;
    private UUID senderId;
    private String senderName;
    private Instant sentAt;
}
