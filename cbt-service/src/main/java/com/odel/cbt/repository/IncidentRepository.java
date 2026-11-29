package com.odel.cbt.repository;

import com.odel.cbt.entity.Incident;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface IncidentRepository extends JpaRepository<Incident, UUID> {
    @Query("select i from Incident i where i.sittingId = ?1 order by i.at")
    List<Incident> forSitting(UUID sittingId);

    @Query("select i from Incident i where i.sittingId in ?1 order by i.at")
    List<Incident> forSittings(Collection<UUID> sittingIds);
}
