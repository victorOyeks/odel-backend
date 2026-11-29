package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A topic of a bank (Bank settings): the choices in every Topic list for the course. */
@Entity
@Table(name = "bank_topics")
@Getter
@Setter
public class BankTopic {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID bankId;
    private String name;
    private int position;
}
