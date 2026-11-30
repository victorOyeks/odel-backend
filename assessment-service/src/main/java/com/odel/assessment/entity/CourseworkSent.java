package com.odel.assessment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The coursework (CA) last sent to the score sheet for one student of a course. */
@Entity
@Table(name = "coursework_sent")
@Getter
@Setter
public class CourseworkSent {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private UUID semesterId;
    private UUID studentId;
    private BigDecimal ca;
    private Instant sentAt;
}
