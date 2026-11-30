package com.odel.support.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/**
 * A help ticket. It sits at one level (the centre coordinator, the ODeL office or the platform team) with a clock: dueAt is when its
 * time at that level runs out (paused while staff wait for the person's answer).
 */
@Entity
@Table(name = "tickets")
@Getter
@Setter
public class Ticket {
    public enum Level { COORDINATOR, ODEL_OFFICE, PROVIDER }

    public enum Status { OPEN, WAITING, RESOLVED, CLOSED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private int number;
    private UUID raisedById;
    private String raisedByName;
    /** The role the person raised it in (STUDENT, CENTRE_COORDINATOR, ...). */
    private String raisedByRole;
    private String raisedByEmail;
    private UUID studentId;
    private String matricNumber;
    private UUID centreId;
    private String centreName;
    private UUID courseId;
    private String courseCode;
    private String category;
    private String subject;
    @Enumerated(EnumType.STRING)
    private Level level;
    @Enumerated(EnumType.STRING)
    private Status status;
    /** The last thing that happened, for the queue's status chip ("Sent back", "Reopened"). */
    private String lastAction;
    private UUID assignedToId;
    private String assignedToName;
    private Instant levelSince;
    private Instant dueAt;
    private Instant pausedAt;
    private boolean dueWarned;
    private Instant resolvedAt;
    @Enumerated(EnumType.STRING)
    private Level resolvedLevel;
    private String resolvedByName;
    private Instant closedAt;
    private boolean closedAutomatically;
    private Integer rating;
    private String ratingComment;
    private Instant createdAt;
    private Instant updatedAt;

    /** "TK-1001". */
    public String label() {
        return "TK-" + number;
    }
}
