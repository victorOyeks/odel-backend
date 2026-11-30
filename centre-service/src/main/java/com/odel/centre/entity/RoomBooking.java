package com.odel.centre.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.util.UUID;

/** A room booked for something that is not a course session (class viewing, mock CBT, a meeting, revision, other), once or weekly. */
@Entity
@Table(name = "room_bookings")
@Getter
@Setter
public class RoomBooking {
    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID centreId;
    private UUID roomId;
    private String roomName;
    private String type;
    private UUID courseId;
    private String courseCode;
    private String title;
    private Instant startsAt;
    private Instant endsAt;
    private UUID seriesId;
    private String status;
    private String cancelReason;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;
}
