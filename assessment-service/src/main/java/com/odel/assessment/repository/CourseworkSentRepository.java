package com.odel.assessment.repository;

import com.odel.assessment.entity.CourseworkSent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface CourseworkSentRepository extends JpaRepository<CourseworkSent, UUID> {
    @Query("select x from CourseworkSent x where x.courseId = ?1 and x.semesterId = ?2")
    List<CourseworkSent> forCourse(UUID courseId, UUID semesterId);
}
