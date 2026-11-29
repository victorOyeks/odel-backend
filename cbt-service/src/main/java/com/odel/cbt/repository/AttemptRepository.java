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

    @Query("select count(a) from Attempt a where a.receiptCode = ?1")
    long receiptUsed(String code);
}
