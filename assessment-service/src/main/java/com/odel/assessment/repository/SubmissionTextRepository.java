package com.odel.assessment.repository;

import com.odel.assessment.entity.SubmissionText;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface SubmissionTextRepository extends JpaRepository<SubmissionText, UUID> {
    @Query("select x from SubmissionText x where x.submissionId = ?1")
    Optional<SubmissionText> findInTenant(UUID submissionId);

    @Query("select x from SubmissionText x where x.submissionId in ?1")
    List<SubmissionText> findAllInTenant(Collection<UUID> submissionIds);
}
