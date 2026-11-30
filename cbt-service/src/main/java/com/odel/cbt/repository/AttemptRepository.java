package com.odel.cbt.repository;

import com.odel.cbt.entity.Attempt;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttemptRepository extends JpaRepository<Attempt, UUID> {
    @Query("select a from Attempt a where a.id = ?1")
    Optional<Attempt> findInTenant(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attempt a where a.id = ?1")
    Optional<Attempt> lock(UUID id);

    @Query("select a from Attempt a where a.tokenHash = ?1")
    Optional<Attempt> byToken(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attempt a where a.tokenHash = ?1")
    Optional<Attempt> lockByToken(String tokenHash);

    @Query("select a from Attempt a where a.candidateId = ?1")
    Optional<Attempt> forCandidate(UUID candidateId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Attempt a where a.candidateId = ?1")
    Optional<Attempt> lockForCandidate(UUID candidateId);

    @Query("select a from Attempt a where a.candidateId in ?1")
    List<Attempt> forCandidates(Collection<UUID> candidateIds);

    @Query("select a from Attempt a where a.slotId = ?1")
    List<Attempt> forSlot(UUID slotId);

    @Query("select a from Attempt a where a.examId = ?1")
    List<Attempt> forExam(UUID examId);

    /** Attempts still being written on a hall computer (removing the computer stops them). */
    @Query("select a from Attempt a where a.computerId = ?1 and a.status = com.odel.cbt.entity.Attempt.Status.IN_PROGRESS")
    List<Attempt> inProgressOn(UUID computerId);

    @Query("select a from Attempt a where a.computerId in ?1 and a.status = com.odel.cbt.entity.Attempt.Status.IN_PROGRESS")
    List<Attempt> inProgressOn(Collection<UUID> computerIds);

    @Query("select count(a) from Attempt a where a.receiptCode = ?1")
    long receiptUsed(String code);

    /** B11: per exam, attempts still writing, waiting for a hall to sync, or submitted but not yet handed to exam-service. */
    @Query("""
            select a.examId, count(a) from Attempt a
            where a.status <> com.odel.cbt.entity.Attempt.Status.SUBMITTED or a.handoverStatus <> com.odel.cbt.entity.Attempt.Handover.DONE
            group by a.examId""")
    List<Object[]> notHandedOverByExam();
}
