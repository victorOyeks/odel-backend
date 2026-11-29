package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Senate's decision on a semester's results, recorded with the minute reference. */
@Entity
@Table(name = "senate_decisions")
@Getter
@Setter
public class SenateDecision {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID semesterId;
    private String decision;
    private String minuteRef;
    private LocalDate meetingOn;
    private String comment;
    private int sheets;
    private UUID recordedBy;
    private String recordedByName;
    private Instant at;
}
