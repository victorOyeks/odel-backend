package com.odel.assessment.repository;

import com.odel.assessment.entity.Assessment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only (never the inherited findById). */
public interface AssessmentRepository extends JpaRepository<Assessment, UUID> {
    @Query("select x from Assessment x where x.id = ?1")
    Optional<Assessment> findInTenant(UUID id);

    @Query("select x from Assessment x where x.id in ?1")
    List<Assessment> findAllInTenant(Collection<UUID> ids);

    @Query("select x from Assessment x where x.courseId = ?1 and x.semesterId = ?2 order by x.closesAt desc")
    List<Assessment> forCourse(UUID courseId, UUID semesterId);

    @Query("select x from Assessment x where x.courseId in ?1 and x.semesterId = ?2 and x.status <> 'DRAFT' order by x.closesAt")
    List<Assessment> publishedForCourses(Collection<UUID> courseIds, UUID semesterId);

    @Query("select x from Assessment x where x.courseId in ?1 and x.semesterId = ?2")
    List<Assessment> forCourses(Collection<UUID> courseIds, UUID semesterId);
}
