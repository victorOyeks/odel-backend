package com.odel.centre.repository;

import com.odel.centre.entity.CentreProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface CentreProfileRepository extends JpaRepository<CentreProfile, UUID> {
    @Query("select x from CentreProfile x where x.centreId = ?1")
    Optional<CentreProfile> findInTenant(UUID centreId);
}
