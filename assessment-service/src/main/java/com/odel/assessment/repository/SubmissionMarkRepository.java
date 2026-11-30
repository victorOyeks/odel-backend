package com.odel.assessment.repository;

import com.odel.assessment.entity.SubmissionMark;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface SubmissionMarkRepository extends JpaRepository<SubmissionMark, UUID> {
    @Query("select x from SubmissionMark x where x.submissionId = ?1")
    List<SubmissionMark> forSubmission(UUID submissionId);

    @Modifying
    @Query("delete from SubmissionMark x where x.submissionId = ?1")
    void deleteForSubmission(UUID submissionId);
}
