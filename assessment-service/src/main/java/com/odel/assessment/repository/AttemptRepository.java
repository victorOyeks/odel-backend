package com.odel.assessment.repository;

import com.odel.assessment.entity.Attempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface AttemptRepository extends JpaRepository<Attempt, UUID> {
    @Query("select x from Attempt x where x.id = ?1")
    Optional<Attempt> findInTenant(UUID id);

    @Query("select x from Attempt x where x.id in ?1")
    List<Attempt> findAllInTenant(Collection<UUID> ids);

    @Query("select x from Attempt x where x.assessmentId = ?1 and x.studentId = ?2 order by x.number")
    List<Attempt> forStudent(UUID assessmentId, UUID studentId);

    @Query("select x from Attempt x where x.assessmentId = ?1")
    List<Attempt> forAssessment(UUID assessmentId);

    @Query("select x from Attempt x where x.assessmentId in ?1")
    List<Attempt> forAssessments(Collection<UUID> assessmentIds);

    @Query("select x from Attempt x where x.assessmentId in ?1 and x.studentId = ?2")
    List<Attempt> forStudentIn(Collection<UUID> assessmentIds, UUID studentId);

    @Query("select x from Attempt x where x.status = 'IN_PROGRESS' and x.endsAt < ?1 order by x.endsAt")
    List<Attempt> runningPast(Instant before, org.springframework.data.domain.Pageable page);

    @Query("""
            select new com.odel.assessment.repository.Counts$AttemptCounts(x.assessmentId, count(distinct x.studentId), sum(x.toMark))
            from Attempt x where x.assessmentId in ?1 and x.status = 'SUBMITTED' group by x.assessmentId""")
    List<Counts.AttemptCounts> countsFor(Collection<UUID> assessmentIds);

    @Query("select count(x) > 0 from Attempt x where x.assessmentId = ?1")
    boolean anyStarted(UUID assessmentId);

    @Query("select x from Attempt x where x.assessmentId in ?1 and x.studentId in ?2 and x.status = 'SUBMITTED'")
    List<Attempt> submittedFor(Collection<UUID> assessmentIds, Collection<UUID> studentIds);
}
