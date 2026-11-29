package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A question a published exam may draw, frozen at publishing. */
@Entity
@Table(name = "exam_pool")
@Getter
@Setter
public class PoolQuestion {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID examId;
    private UUID questionId;
    private int number;
    private int version;
    private String type;
    private UUID topicId;
    private String topicName;
    private String difficulty;
    private double marks;
    private String text;
    private String options;
    private String markingGuide;
}
