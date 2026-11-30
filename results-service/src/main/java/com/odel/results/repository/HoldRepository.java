package com.odel.results.repository;

import com.odel.results.entity.Hold;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface HoldRepository extends JpaRepository<Hold, UUID> {
    @Query("select x from Hold x where x.id = ?1")
    Optional<Hold> findInTenant(UUID id);

    @Query("select h from Hold h where h.semesterId = ?1 order by h.createdAt desc")
    List<Hold> forSemester(UUID semesterId);

    @Query("select h from Hold h where h.studentId = ?1 and h.semesterId = ?2 and h.status = com.odel.results.entity.Hold.Status.ACTIVE")
    Optional<Hold> active(UUID studentId, UUID semesterId);

    /** B10: every hold of a student still in force, whatever the semester (a transcript waits for them). */
    @Query("select h from Hold h where h.studentId = ?1 and h.status = com.odel.results.entity.Hold.Status.ACTIVE")
    java.util.List<Hold> activeForStudent(UUID studentId);
}
