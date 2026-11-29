package com.odel.exam.repository;

import com.odel.exam.entity.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface ScoreBatchRepository extends JpaRepository<ScoreBatch, UUID> {
    @Query("select x from ScoreBatch x where x.id = ?1")
    Optional<ScoreBatch> findInTenant(UUID id);
}
