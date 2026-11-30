package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A help article (H-03, FQ-02): the university's own, or platform-wide (written by the platform team, platform tenant). */
@Entity
@Table(name = "articles")
@Getter
@Setter
public class Article {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    public enum Status { DRAFT, PUBLISHED, UNPUBLISHED }

    public enum Audience { STUDENTS, STAFF, EVERYONE }

    private String title;
    private String body;
    private String category;
    @Enumerated(EnumType.STRING)
    private Audience audience;
    private String searchWords;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String createdByName;
    private String updatedByName;
    private Instant createdAt;
    private Instant updatedAt;
}
