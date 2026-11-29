package com.odel.live.repository;

import com.odel.live.entity.Series;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SeriesRepository extends JpaRepository<Series, UUID> {
    @Query("select s from Series s where s.id = ?1")
    Optional<Series> findInTenant(UUID id);

    @Query("select s from Series s where s.id in ?1")
    List<Series> inTenant(Collection<UUID> ids);

    @Query("select s.eventId from Series s where s.hostUserId = ?1 and s.eventId is not null")
    List<String> eventIdsOf(UUID hostUserId);
}
