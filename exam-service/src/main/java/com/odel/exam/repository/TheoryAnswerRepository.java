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
public interface TheoryAnswerRepository extends JpaRepository<TheoryAnswer, UUID> {
    @Query("select x from TheoryAnswer x where x.id = ?1")
    Optional<TheoryAnswer> findInTenant(UUID id);

    @Query("select a from TheoryAnswer a where a.examId = ?1 order by a.candidateCode")
    List<TheoryAnswer> forExam(UUID examId);

    @Query("select a from TheoryAnswer a where a.examId = ?1 and a.questionId = ?2 order by a.candidateCode")
    List<TheoryAnswer> forQuestion(UUID examId, UUID questionId);

    @Query("select a from TheoryAnswer a where a.submissionId = ?1")
    List<TheoryAnswer> forSubmission(UUID submissionId);

    @Query("select a from TheoryAnswer a where a.submissionId = ?1 and a.questionId = ?2")
    Optional<TheoryAnswer> find(UUID submissionId, UUID questionId);

    @Modifying
    @Query("delete from TheoryAnswer a where a.submissionId = ?1")
    void deleteForSubmission(UUID submissionId);
}
