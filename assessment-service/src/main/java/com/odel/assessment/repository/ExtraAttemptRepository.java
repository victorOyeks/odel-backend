package com.odel.assessment.repository;

import com.odel.assessment.entity.ExtraAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface ExtraAttemptRepository extends JpaRepository<ExtraAttempt, UUID> {
    @Query("select x from ExtraAttempt x where x.assessmentId = ?1 and x.studentId = ?2")
    Optional<ExtraAttempt> forStudent(UUID assessmentId, UUID studentId);

    @Query("select x from ExtraAttempt x where x.assessmentId in ?1")
    List<ExtraAttempt> forAssessments(Collection<UUID> assessmentIds);
}
