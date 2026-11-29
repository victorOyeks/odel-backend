package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The sheet's timeline: submitted, returned, approved, Senate, published (with comments and the lecturer's answers). */
@Entity
@Table(name = "sheet_events")
@Getter
@Setter
public class SheetEvent {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sheetId;
    private String action;
    private String stepKind;
    private String comment;
    private String answer;
    private UUID actorId;
    private String actorName;
    private String actorRole;
    private Instant at;
}
