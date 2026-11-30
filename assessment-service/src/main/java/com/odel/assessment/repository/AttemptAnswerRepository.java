package com.odel.assessment.repository;

import com.odel.assessment.entity.AttemptAnswer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface AttemptAnswerRepository extends JpaRepository<AttemptAnswer, UUID> {
    @Query("select x from AttemptAnswer x where x.attemptId = ?1")
    List<AttemptAnswer> forAttempt(UUID attemptId);

    @Query("select x from AttemptAnswer x where x.attemptId in ?1")
    List<AttemptAnswer> forAttempts(Collection<UUID> attemptIds);

    @Query("select x from AttemptAnswer x where x.attemptId = ?1 and x.questionId = ?2")
    Optional<AttemptAnswer> find(UUID attemptId, UUID questionId);

    @Query("select x from AttemptAnswer x where x.assessmentId = ?1")
    List<AttemptAnswer> forAssessment(UUID assessmentId);

    @Query("select x from AttemptAnswer x where x.questionId = ?1")
    List<AttemptAnswer> forQuestion(UUID questionId);

    /**
     * Short answers of submitted attempts for the given questions. marked: "ALL", "YES" or "NO". Every centre, or only the given
     * centres (a facilitator's).
     */
    @Query("""
            select x from AttemptAnswer x where x.assessmentId = ?1 and x.questionId in ?2
              and exists (select a from Attempt a where a.id = x.attemptId and a.status = 'SUBMITTED'
                          and (?4 = true or a.centreId in ?5))
              and (?3 = 'ALL' or (?3 = 'YES' and x.awarded is not null) or (?3 = 'NO' and x.awarded is null))
            order by x.savedAt""")
    Page<AttemptAnswer> shortAnswers(UUID assessmentId, Collection<UUID> questionIds, String marked, boolean everyCentre,
                                     Collection<UUID> centreIds, Pageable page);
}
