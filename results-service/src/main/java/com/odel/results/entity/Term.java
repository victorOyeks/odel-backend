package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A student's published semester: GPA, CGPA and standing as she sees them (worked out again when a change applies). */
@Entity
@Table(name = "terms")
@Getter
@Setter
public class Term {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID studentId;
    private UUID semesterId;
    private String sessionName;
    private int semesterNumber;
    private Integer level;
    private int units;
    private int points;
    private BigDecimal gpa;
    private int cumUnits;
    private int cumPoints;
    private BigDecimal cgpa;
    private int unitsPassed;
    private int cumUnitsPassed;
    private int pending;
    private String standing;
    /** RELEASED or HELD. */
    private String status;
    private Instant publishedAt;
    private Instant amendedAt;
    private Instant toldAt;
}
