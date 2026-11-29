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
public interface PaperRepository extends JpaRepository<Paper, UUID> {
    @Query("select x from Paper x where x.id = ?1")
    Optional<Paper> findInTenant(UUID id);

    @Query("select p from Paper p where p.examId = ?1 and p.studentId = ?2 and p.variant = ?3")
    Optional<Paper> find(UUID examId, UUID studentId, int variant);

    @Query("select count(p) from Paper p where p.examId = ?1")
    long countForExam(UUID examId);
}
