package com.odel.results.repository;

import com.odel.results.entity.HistoryResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface HistoryResultRepository extends JpaRepository<HistoryResult, UUID> {
    @Query("select x from HistoryResult x where x.id = ?1")
    Optional<HistoryResult> findInTenant(UUID id);

    @Query("select h from HistoryResult h where h.studentId = ?1")
    List<HistoryResult> forStudent(UUID studentId);

    @Query("select h from HistoryResult h where h.studentId in ?1")
    List<HistoryResult> forStudents(Collection<UUID> studentIds);
}
