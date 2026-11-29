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
public interface QuestionRepository extends JpaRepository<Question, UUID> {
    @Query("select x from Question x where x.id = ?1")
    Optional<Question> findInTenant(UUID id);

    @Query("select q from Question q where q.bankId = ?1 order by q.number")
    List<Question> forBank(UUID bankId);

    @Query("select q from Question q where q.bankId = ?1 and q.status = com.odel.exam.entity.Question.Status.APPROVED order by q.number")
    List<Question> approved(UUID bankId);

    @Query("select q from Question q where q.id in ?1")
    List<Question> inTenant(Collection<UUID> ids);

    @Query("select count(q) from Question q where q.topicId = ?1 and q.status <> com.odel.exam.entity.Question.Status.RETIRED")
    long countByTopic(UUID topicId);
}
