package com.odel.results.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A coursework file checked row by row; nothing changes on the sheet until confirmed. */
@Entity
@Table(name = "ca_uploads")
@Getter
@Setter
public class CaUpload {

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID sheetId;
    private String fileName;
    private String rowsJson;
    private String status;
    private Instant createdAt;
}
