package com.odel.centre.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A message from the coordinator, the ODeL office or the director (CD-08, CD-08b, DR-05/05b/05c). */
@Entity
@Table(name = "messages")
@Getter
@Setter
public class CentreMessage {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private String centreName;
    private String subject;
    private String body;
    private UUID senderId;
    private String senderName;
    private String senderRole;
    private String audience;
    private int recipientCount;
    private Instant createdAt;
}
