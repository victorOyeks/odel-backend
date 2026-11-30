package com.odel.results.repository;

import com.odel.results.entity.Sheet;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SheetRepository extends JpaRepository<Sheet, UUID> {
    @Query("select x from Sheet x where x.id = ?1")
    Optional<Sheet> findInTenant(UUID id);

    @Query("select s from Sheet s where s.semesterId = ?1 order by s.courseCode")
    List<Sheet> forSemester(UUID semesterId);

    @Query("select s from Sheet s where s.courseId = ?1 and s.semesterId = ?2")
    Optional<Sheet> find(UUID courseId, UUID semesterId);

    @Query("select s from Sheet s where s.id in ?1")
    List<Sheet> findAllInTenant(Collection<UUID> ids);

    @Query("select s from Sheet s where s.status = com.odel.results.entity.Sheet.Status.SUBMITTED")
    List<Sheet> inChain();

    @Query("select s from Sheet s where s.sessionId = ?1")
    List<Sheet> forSession(UUID sessionId);

    /** Every sheet of the university (the @TenantId filter applies to queries). reporting-service's overview (B7). */
    @Query("select s from Sheet s")
    List<Sheet> allInTenant();
}
