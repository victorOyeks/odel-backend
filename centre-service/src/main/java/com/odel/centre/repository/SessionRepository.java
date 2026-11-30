package com.odel.centre.repository;

import com.odel.centre.entity.CentreSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SessionRepository extends JpaRepository<CentreSession, UUID> {
    @Query("select s from CentreSession s where s.id = ?1")
    Optional<CentreSession> findInTenant(UUID id);

    @Query("select s from CentreSession s where s.centreId = ?1 order by s.startsAt")
    List<CentreSession> forCentre(UUID centreId);

    @Query("select s from CentreSession s where s.centreId = ?1 and s.startsAt < ?3 and s.endsAt > ?2 order by s.startsAt")
    List<CentreSession> forCentreBetween(UUID centreId, Instant from, Instant to);

    @Query("select s from CentreSession s where s.roomId = ?1 and s.status = com.odel.centre.entity.CentreSession.Status.SCHEDULED and s.startsAt < ?3 and s.endsAt > ?2")
    List<CentreSession> roomBusy(UUID roomId, Instant from, Instant to);

    @Query("select s from CentreSession s where s.checkInOpen = true and s.status = com.odel.centre.entity.CentreSession.Status.SCHEDULED")
    List<CentreSession> checkInOpen();

    /** Check-ins closed by the coordinator at or after `since` (a code typed just after closing says "closed", not "wrong"). */
    @Query("select s from CentreSession s where s.checkInOpen = false and s.checkInClosedAt >= ?1 and s.status = com.odel.centre.entity.CentreSession.Status.SCHEDULED")
    List<CentreSession> checkInClosedSince(Instant since);

    @Query("select s from CentreSession s where s.id in ?1")
    List<CentreSession> byIds(java.util.Collection<UUID> ids);

    /** B11: the semester's scheduled tutorials that start after the close. */
    @Query("select s from CentreSession s where s.semesterId = ?1 and s.startsAt > ?2 and s.kind = com.odel.centre.entity.CentreSession.Kind.TUTORIAL and s.status = com.odel.centre.entity.CentreSession.Status.SCHEDULED order by s.startsAt")
    List<CentreSession> tutorialsAfter(UUID semesterId, Instant after);
}
