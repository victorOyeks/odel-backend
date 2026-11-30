package com.odel.centre.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** One step in an issue's history: who wrote what, and the status before and after. */
@Entity
@Table(name = "centre_issue_updates")
@Getter
@Setter
public class CentreIssueUpdate {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID issueId;
    private String statusFrom;
    private String statusTo;
    private String assignedTo;
    private String note;
    private String byName;
    private String byRole;
    private Instant at;
}
