package com.odel.centre.repository;

import com.odel.centre.entity.CentreMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface MessageRepository extends JpaRepository<CentreMessage, UUID> {
    @Query("select x from CentreMessage x where x.id = ?1")
    Optional<CentreMessage> findInTenant(UUID id);

    @Query("select x from CentreMessage x order by x.createdAt desc")
    Page<CentreMessage> all(Pageable page);

    @Query("select x from CentreMessage x where x.centreId in ?1 order by x.createdAt desc")
    Page<CentreMessage> forCentres(Collection<UUID> centreIds, Pageable page);
}
