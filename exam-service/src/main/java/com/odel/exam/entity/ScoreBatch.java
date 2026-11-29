package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Paper exam scores from a file or typed in, with their row report, until confirmed. */
@Entity
@Table(name = "score_batches")
@Getter
@Setter
public class ScoreBatch {
    public enum Source { FILE, TYPED }

    public enum Status { CHECKED, CONFIRMED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    @Enumerated(EnumType.STRING)
    private Source source;
    private String fileName;
    private String fileKey;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(name = "rows")
    private String rows;
    private String missing;
    private Instant checkedAt;
    private String checkedByName;
    private Instant confirmedAt;
}
