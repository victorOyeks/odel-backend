package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A registered student on a score sheet: coursework, exam, and the total and grade worked out from her programme's rules. */
@Entity
@Table(name = "sheet_rows")
@Getter
@Setter
public class SheetRow {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sheetId;
    private UUID studentId;
    private UUID userId;
    private String matricNumber;
    private String fullName;
    private UUID centreId;
    private String centreName;
    private UUID programmeId;
    private Integer level;
    private BigDecimal ca;
    /** Out of examMax (exam-service's paper total, or the exam weight when typed). */
    private BigDecimal exam;
    private BigDecimal examMax;
    /** EXAM (exam-service), TYPED (by the lecturer where exam-service has none), CHANGE (a change request), NONE. */
    private String examSource;
    private String examStatus;
    private String decision;
    private Integer total;
    private String grade;
    private Integer point;
    /** Set by a change request (after submission). */
    private boolean changed;
    private Instant updatedAt;
    /** The row as it was when the sheet was last returned to the lecturer (null: never returned). */
    private Instant wasAt;
    private BigDecimal wasCa;
    private BigDecimal wasExam;
    private BigDecimal wasExamMax;
    private String wasDecision;
    private Integer wasTotal;
    private String wasGrade;
}
