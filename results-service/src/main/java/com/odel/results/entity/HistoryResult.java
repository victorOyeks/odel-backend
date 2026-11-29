package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A course result from before the platform (imported), for CGPA history and graduation. */
@Entity
@Table(name = "history_results")
@Getter
@Setter
public class HistoryResult {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID studentId;
    private String sessionName;
    private int semesterNumber;
    private String courseCode;
    private String courseTitle;
    private int units;
    private String grade;
    private int point;
    private Integer total;
    private Instant importedAt;
    private String importedByName;
}
