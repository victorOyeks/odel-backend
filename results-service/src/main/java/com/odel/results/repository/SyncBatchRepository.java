package com.odel.results.repository;

import com.odel.results.entity.SyncBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SyncBatchRepository extends JpaRepository<SyncBatch, UUID> {
    @Query("select x from SyncBatch x where x.id = ?1")
    Optional<SyncBatch> findInTenant(UUID id);

    @Query("select b from SyncBatch b where b.semesterId = ?1 order by b.createdAt desc")
    List<SyncBatch> forSemester(UUID semesterId);
}
