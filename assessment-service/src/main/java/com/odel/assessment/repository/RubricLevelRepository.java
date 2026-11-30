package com.odel.assessment.repository;

import com.odel.assessment.entity.RubricLevel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface RubricLevelRepository extends JpaRepository<RubricLevel, UUID> {
    @Query("select x from RubricLevel x where x.assessmentId = ?1 order by x.position")
    List<RubricLevel> forAssessment(UUID assessmentId);

    @Modifying
    @Query("delete from RubricLevel x where x.assessmentId = ?1")
    void deleteForAssessment(UUID assessmentId);
}
