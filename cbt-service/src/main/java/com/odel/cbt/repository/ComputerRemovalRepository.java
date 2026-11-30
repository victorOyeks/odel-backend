package com.odel.cbt.repository;

import com.odel.cbt.entity.ComputerRemoval;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ComputerRemovalRepository extends JpaRepository<ComputerRemoval, String> {
    @Query("select r from ComputerRemoval r where r.tokenHash = ?1")
    Optional<ComputerRemoval> byToken(String tokenHash);

    @Query("select r from ComputerRemoval r where r.attemptId = ?1")
    List<ComputerRemoval> forAttempt(UUID attemptId);

    /** The attempt's highest stored seq (answers and refusals), 0 before any. */
    @Query(value = "select coalesce(max(seq), 0) from answer_events where attempt_id = ?1", nativeQuery = true)
    int maxSeq(UUID attemptId);

    /** How the changes from removed computers ended, per attempt of a sitting: rows of (attempt id, outcome, count). */
    @Query(value = """
            select x.attempt_id, x.outcome, count(*) from removed_computer_changes x join attempts a on a.id = x.attempt_id and a.tenant_id = x.tenant_id
            where a.sitting_id = ?1 group by x.attempt_id, x.outcome""", nativeQuery = true)
    List<Object[]> outcomesForSitting(UUID sittingId);
}
