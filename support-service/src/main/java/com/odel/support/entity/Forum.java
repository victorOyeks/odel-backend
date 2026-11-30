package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A course offering's forum (a course in a semester), made the first time anyone opens it. */
@Entity
@Table(name = "forums")
@Getter
@Setter
public class Forum {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private UUID semesterId;
    private String courseCode;
    private String courseTitle;
    private String semesterLabel;
    private Instant createdAt;
}
