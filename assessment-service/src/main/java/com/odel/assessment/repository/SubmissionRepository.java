package com.odel.assessment.repository;

import com.odel.assessment.entity.Submission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface SubmissionRepository extends JpaRepository<Submission, UUID> {
    @Query("select x from Submission x where x.id = ?1")
    Optional<Submission> findInTenant(UUID id);

    @Query("select x from Submission x where x.id in ?1")
    List<Submission> findAllInTenant(Collection<UUID> ids);

    @Query("select x from Submission x where x.assessmentId = ?1 and x.studentId = ?2")
    Optional<Submission> forStudent(UUID assessmentId, UUID studentId);

    @Query("select x from Submission x where x.assessmentId = ?1")
    List<Submission> forAssessment(UUID assessmentId);

    @Query("select x from Submission x where x.assessmentId in ?1")
    List<Submission> forAssessments(Collection<UUID> assessmentIds);

    @Query("select x from Submission x where x.assessmentId in ?1 and x.studentId = ?2")
    List<Submission> forStudentIn(Collection<UUID> assessmentIds, UUID studentId);

    @Query("""
            select new com.odel.assessment.repository.Counts$SubmissionCounts(x.assessmentId, count(x),
                sum(case when x.status = 'SUBMITTED' then 1 else 0 end),
                sum(case when x.flagged = true and (x.originalityDecision is null or x.originalityDecision <> 'CLEARED') then 1 else 0 end),
                sum(case when x.late = true then 1 else 0 end),
                sum(case when x.status = 'RELEASED' then 1 else 0 end))
            from Submission x where x.assessmentId in ?1 group by x.assessmentId""")
    List<Counts.SubmissionCounts> countsFor(Collection<UUID> assessmentIds);

    @Query("select x from Submission x where x.courseId = ?1 and x.flagged = true order by x.submittedAt")
    List<Submission> flaggedInCourse(UUID courseId);

    @Query("select x from Submission x where x.assessmentId in ?1 and x.studentId in ?2")
    List<Submission> forStudents(Collection<UUID> assessmentIds, Collection<UUID> studentIds);

    @Query("select x.studentId from Submission x where x.assessmentId = ?1")
    List<UUID> studentsWhoSubmitted(UUID assessmentId);

    /**
     * MK-01 with a filter on the submissions themselves: NOT_MARKED, MARKED, LATE, FLAGGED or RELEASED; in the given centres; search
     * by name or matric number ("" for none). Ordered by name.
     */
    @Query("""
            select x from Submission x where x.assessmentId = ?1 and x.centreId in ?2
              and (?3 = '' or lower(x.fullName) like ?3 or lower(x.matricNumber) like ?3)
              and ((?4 = 'NOT_MARKED' and x.status = 'SUBMITTED')
                or (?4 = 'MARKED' and x.status = 'MARKED')
                or (?4 = 'RELEASED' and x.status = 'RELEASED')
                or (?4 = 'LATE' and x.late = true)
                or (?4 = 'FLAGGED' and x.flagged = true))
            order by x.fullName""")
    org.springframework.data.domain.Page<Submission> filtered(UUID assessmentId, Collection<UUID> centreIds, String like, String filter,
                                                              org.springframework.data.domain.Pageable page);
}
