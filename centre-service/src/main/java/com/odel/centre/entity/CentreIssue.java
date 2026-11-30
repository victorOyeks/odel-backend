package com.odel.centre.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A problem at a study centre (power, internet, equipment, security): open, assigned, resolved. */
@Entity
@Table(name = "centre_issues")
@Getter
@Setter
public class CentreIssue {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private String centreName;
    private String type;
    private String title;
    private String description;
    private UUID roomId;
    private String roomName;
    private boolean affectsExams;
    private String status;
    private String assignedTo;
    private UUID loggedById;
    private String loggedByName;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant resolvedAt;
}
