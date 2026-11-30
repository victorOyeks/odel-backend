package com.odel.results.repository;

import com.odel.results.entity.ChangeRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface ChangeRequestRepository extends JpaRepository<ChangeRequest, UUID> {
    @Query("select x from ChangeRequest x where x.id = ?1")
    Optional<ChangeRequest> findInTenant(UUID id);

    @Query("select c from ChangeRequest c order by c.requestedAt desc")
    List<ChangeRequest> newestFirst();

    @Query("select c from ChangeRequest c where c.sheetId = ?1 and c.studentId = ?2 and c.status in (com.odel.results.entity.ChangeRequest.Status.WAITING_HOD, com.odel.results.entity.ChangeRequest.Status.WAITING_DIRECTOR)")
    Optional<ChangeRequest> open(UUID sheetId, UUID studentId);

    @Query("select c from ChangeRequest c where c.studentId = ?1 and c.status = com.odel.results.entity.ChangeRequest.Status.APPLIED order by c.directorAt")
    List<ChangeRequest> appliedFor(UUID studentId);

    @Query("select count(c) from ChangeRequest c where c.semesterId = ?1 and c.status in (com.odel.results.entity.ChangeRequest.Status.WAITING_HOD, com.odel.results.entity.ChangeRequest.Status.WAITING_DIRECTOR)")
    long countOpenInSemester(UUID semesterId);
}
