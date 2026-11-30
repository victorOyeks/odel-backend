package com.odel.assessment.repository;

import com.odel.assessment.entity.RubricCriterion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface RubricCriterionRepository extends JpaRepository<RubricCriterion, UUID> {
    @Query("select x from RubricCriterion x where x.assessmentId = ?1 order by x.position")
    List<RubricCriterion> forAssessment(UUID assessmentId);

    @Modifying
    @Query("delete from RubricCriterion x where x.assessmentId = ?1")
    void deleteForAssessment(UUID assessmentId);
}
