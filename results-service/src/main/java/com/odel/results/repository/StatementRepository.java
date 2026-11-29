package com.odel.results.repository;

import com.odel.results.entity.Statement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface StatementRepository extends JpaRepository<Statement, UUID> {
    @Query("select x from Statement x where x.id = ?1")
    Optional<Statement> findInTenant(UUID id);

    @Query("select s from Statement s where s.code = ?1")
    Optional<Statement> byCode(String code);

    @Query("select s from Statement s where s.studentId = ?1 and s.semesterId = ?2 and s.replacedAt is null")
    Optional<Statement> current(UUID studentId, UUID semesterId);

    @Query("select s from Statement s where s.studentId = ?1 and s.semesterId = ?2 order by s.version")
    List<Statement> all(UUID studentId, UUID semesterId);
}
