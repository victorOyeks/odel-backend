package com.odel.results.repository;

import com.odel.results.entity.SyncRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SyncRecordRepository extends JpaRepository<SyncRecord, UUID> {
    @Query("select x from SyncRecord x where x.id = ?1")
    Optional<SyncRecord> findInTenant(UUID id);

    @Query("select r from SyncRecord r where r.batchId = ?1 order by r.matricNumber, r.courseCode")
    List<SyncRecord> forBatch(UUID batchId);

    @Query("select r from SyncRecord r where r.status = ?1")
    List<SyncRecord> withStatus(String status);
}
