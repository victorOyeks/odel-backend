package com.odel.results.repository;

import com.odel.results.entity.Publication;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface PublicationRepository extends JpaRepository<Publication, UUID> {
    @Query("select x from Publication x where x.id = ?1")
    Optional<Publication> findInTenant(UUID id);

    @Query("select p from Publication p where p.semesterId = ?1 order by p.createdAt desc")
    List<Publication> forSemester(UUID semesterId);

    @Query("select p from Publication p where p.semesterId = ?1 and p.status = com.odel.results.entity.Publication.Status.SCHEDULED")
    Optional<Publication> scheduled(UUID semesterId);

    @Query("select p from Publication p where p.status = com.odel.results.entity.Publication.Status.SCHEDULED and p.scheduledFor <= ?1")
    List<Publication> due(java.time.Instant now);
}
