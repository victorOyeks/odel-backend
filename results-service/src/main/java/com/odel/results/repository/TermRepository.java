package com.odel.results.repository;

import com.odel.results.entity.Term;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface TermRepository extends JpaRepository<Term, UUID> {
    @Query("select x from Term x where x.id = ?1")
    Optional<Term> findInTenant(UUID id);

    @Query("select t from Term t where t.studentId = ?1 order by t.sessionName, t.semesterNumber")
    List<Term> forStudent(UUID studentId);

    @Query("select t from Term t where t.studentId = ?1 and t.semesterId = ?2")
    Optional<Term> find(UUID studentId, UUID semesterId);

    @Query("select t from Term t where t.semesterId = ?1")
    List<Term> forSemester(UUID semesterId);
}
