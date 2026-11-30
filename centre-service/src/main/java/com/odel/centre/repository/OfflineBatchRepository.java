package com.odel.centre.repository;

import com.odel.centre.entity.OfflineBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface OfflineBatchRepository extends JpaRepository<OfflineBatch, UUID> {
    @Query("select x from OfflineBatch x where x.batchId = ?1")
    Optional<OfflineBatch> byBatchId(UUID batchId);
}
