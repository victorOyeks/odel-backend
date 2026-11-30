package com.odel.assessment.repository;

import com.odel.assessment.entity.SubmissionSource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface SubmissionSourceRepository extends JpaRepository<SubmissionSource, UUID> {
    @Query("select x from SubmissionSource x where x.submissionId = ?1 order by x.position")
    List<SubmissionSource> forSubmission(UUID submissionId);

    @Query("select x from SubmissionSource x where x.submissionId in ?1 and x.position = 0")
    List<SubmissionSource> topSources(Collection<UUID> submissionIds);

    @Modifying
    @Query("delete from SubmissionSource x where x.submissionId = ?1")
    void deleteForSubmission(UUID submissionId);
}
