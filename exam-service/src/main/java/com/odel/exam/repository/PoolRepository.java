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
public interface PoolRepository extends JpaRepository<PoolQuestion, UUID> {
    @Query("select x from PoolQuestion x where x.id = ?1")
    Optional<PoolQuestion> findInTenant(UUID id);

    @Query("select p from PoolQuestion p where p.examId = ?1 order by p.number")
    List<PoolQuestion> forExam(UUID examId);

    @Modifying
    @Query("delete from PoolQuestion p where p.examId = ?1")
    void deleteForExam(UUID examId);
}
