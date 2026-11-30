package com.odel.assessment.repository;

import com.odel.assessment.entity.Extension;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface ExtensionRepository extends JpaRepository<Extension, UUID> {
    @Query("select x from Extension x where x.id = ?1")
    Optional<Extension> findInTenant(UUID id);

    @Query("select x from Extension x where x.assessmentId = ?1 order by x.askedAt desc")
    List<Extension> forAssessment(UUID assessmentId);

    @Query("select x from Extension x where x.assessmentId in ?1")
    List<Extension> forAssessments(Collection<UUID> assessmentIds);

    @Query("select x from Extension x where x.assessmentId = ?1 and x.studentId = ?2 order by x.askedAt desc")
    List<Extension> forStudent(UUID assessmentId, UUID studentId);

    @Query("select x from Extension x where x.assessmentId in ?1 and x.studentId in ?2 and x.status = 'APPROVED'")
    List<Extension> approvedFor(Collection<UUID> assessmentIds, Collection<UUID> studentIds);
}
