package com.odel.academic.repository;

import com.odel.academic.entity.Promotion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-scoped through @TenantId: queries only ever see the current university. */
public interface PromotionRepository extends JpaRepository<Promotion, UUID> {
    /** By id within the current university: a JPQL query, because Hibernate's find() by id skips the @TenantId filter. */
    @Override
    @Query("select x from Promotion x where x.id = ?1")
    Optional<Promotion> findById(UUID id);

    @Query("select x from Promotion x where x.sessionId = ?1 order by x.appliedAt desc")
    List<Promotion> forSession(UUID sessionId);
}
