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
public interface BankTopicRepository extends JpaRepository<BankTopic, UUID> {
    @Query("select x from BankTopic x where x.id = ?1")
    Optional<BankTopic> findInTenant(UUID id);

    @Query("select t from BankTopic t where t.bankId = ?1 order by t.position")
    List<BankTopic> forBank(UUID bankId);
}
