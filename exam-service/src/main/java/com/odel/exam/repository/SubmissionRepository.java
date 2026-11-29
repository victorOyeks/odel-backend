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
public interface SubmissionRepository extends JpaRepository<Submission, UUID> {
    @Query("select x from Submission x where x.id = ?1")
    Optional<Submission> findInTenant(UUID id);

    @Query("select s from Submission s where s.attemptId = ?1")
    Optional<Submission> byAttempt(UUID attemptId);

    @Query("select s from Submission s where s.examId = ?1 and s.studentId = ?2")
    Optional<Submission> byStudent(UUID examId, UUID studentId);

    @Query("select s from Submission s where s.examId = ?1")
    List<Submission> forExam(UUID examId);

    @Query("select count(s) from Submission s where s.examId = ?1")
    long countForExam(UUID examId);

    @Query("select s.candidateCode from Submission s where s.examId = ?1")
    List<String> codes(UUID examId);
}
