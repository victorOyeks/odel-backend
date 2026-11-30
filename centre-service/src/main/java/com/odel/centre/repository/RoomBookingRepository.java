package com.odel.centre.repository;

import com.odel.centre.entity.RoomBooking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface RoomBookingRepository extends JpaRepository<RoomBooking, UUID> {
    @Query("select b from RoomBooking b where b.id = ?1")
    Optional<RoomBooking> findInTenant(UUID id);

    /** Scheduled bookings of a room that overlap the time. */
    @Query("select b from RoomBooking b where b.roomId = ?1 and b.status = 'SCHEDULED' and b.startsAt < ?3 and b.endsAt > ?2")
    List<RoomBooking> roomBusy(UUID roomId, Instant from, Instant to);

    /** Scheduled bookings of the centre's rooms that overlap the time (free-room suggestions, the week's timetable). */
    @Query("select b from RoomBooking b where b.centreId = ?1 and b.status = 'SCHEDULED' and b.startsAt < ?3 and b.endsAt > ?2 order by b.startsAt")
    List<RoomBooking> centreBetween(UUID centreId, Instant from, Instant to);

    @Query("select b from RoomBooking b where b.seriesId = ?1 and b.status = 'SCHEDULED' and b.startsAt >= ?2 order by b.startsAt")
    List<RoomBooking> seriesFrom(UUID seriesId, Instant from);
}
