package com.odel.exam.repository;

import com.odel.exam.entity.OnlineSitting;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface OnlineSittingRepository extends JpaRepository<OnlineSitting, UUID> {
    @Query("select s from OnlineSitting s where s.id = ?1")
    Optional<OnlineSitting> findInTenant(UUID id);

    @Query("select s from OnlineSitting s where s.examId = ?1 and s.studentId = ?2")
    Optional<OnlineSitting> find(UUID examId, UUID studentId);

    @Query("select s from OnlineSitting s where s.studentId = ?1 and s.examId in ?2")
    List<OnlineSitting> forStudent(UUID studentId, Collection<UUID> examIds);

    /** The review queue of one exam: the most flags first, then by name; reviews in the given states, matching the search. */
    @Query("""
            select s from OnlineSitting s
            where s.examId = ?1 and s.review in ?2 and s.status = com.odel.exam.entity.OnlineSitting.Status.SUBMITTED
              and (lower(s.fullName) like ?3 or lower(s.matricNumber) like ?3)
            order by s.flagCount desc, s.fullName""")
    Page<OnlineSitting> queue(UUID examId, Collection<OnlineSitting.Review> reviews, String pattern, Pageable page);

    /** Per exam: sittings, submitted, to review, cleared, referred (the exam picker's counts). */
    @Query("""
            select s.examId, count(s),
                   sum(case when s.status = com.odel.exam.entity.OnlineSitting.Status.SUBMITTED then 1 else 0 end),
                   sum(case when s.review = com.odel.exam.entity.OnlineSitting.Review.PENDING then 1 else 0 end),
                   sum(case when s.review = com.odel.exam.entity.OnlineSitting.Review.CLEARED then 1 else 0 end),
                   sum(case when s.review = com.odel.exam.entity.OnlineSitting.Review.REFERRED then 1 else 0 end)
            from OnlineSitting s where s.examId in ?1 group by s.examId""")
    List<Object[]> counts(Collection<UUID> examIds);

    /** Sittings whose result waits for a review or a panel outcome, or whose outcome is a zero (results to B6). */
    @Query("""
            select s from OnlineSitting s where s.examId in ?1
              and (s.review = com.odel.exam.entity.OnlineSitting.Review.PENDING
                   or s.review = com.odel.exam.entity.OnlineSitting.Review.REFERRED)""")
    List<OnlineSitting> reviewed(Collection<UUID> examIds);

    @Query("select count(s) from OnlineSitting s where s.examId = ?1 and s.startedAt is not null")
    long startedCount(UUID examId);
}
