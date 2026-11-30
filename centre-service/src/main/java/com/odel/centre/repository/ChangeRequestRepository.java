package com.odel.centre.repository;

import com.odel.centre.entity.ChangeRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface ChangeRequestRepository extends JpaRepository<ChangeRequest, UUID> {
    @Query("select x from ChangeRequest x where x.id = ?1")
    Optional<ChangeRequest> findInTenant(UUID id);

    @Query("select x from ChangeRequest x where x.centreId = ?1 order by x.requestedAt desc")
    List<ChangeRequest> forCentre(UUID centreId);

    @Query("select x from ChangeRequest x order by x.requestedAt desc")
    List<ChangeRequest> all();
}
