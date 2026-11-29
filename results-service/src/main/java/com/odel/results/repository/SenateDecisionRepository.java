package com.odel.results.repository;

import com.odel.results.entity.SenateDecision;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SenateDecisionRepository extends JpaRepository<SenateDecision, UUID> {
    @Query("select x from SenateDecision x where x.id = ?1")
    Optional<SenateDecision> findInTenant(UUID id);

    @Query("select d from SenateDecision d where d.semesterId = ?1 order by d.at desc")
    List<SenateDecision> forSemester(UUID semesterId);
}
