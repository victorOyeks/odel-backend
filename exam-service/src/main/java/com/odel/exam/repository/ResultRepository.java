package com.odel.exam.repository;

import com.odel.exam.entity.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface ResultRepository extends JpaRepository<Result, UUID> {
    @Query("select x from Result x where x.id = ?1")
    Optional<Result> findInTenant(UUID id);

    @Query("select r from Result r where r.examId = ?1 order by r.matricNumber")
    List<Result> forExam(UUID examId);

    @Query("select r from Result r where r.examId = ?1 and r.studentId = ?2")
    Optional<Result> find(UUID examId, UUID studentId);

    @Query("select r from Result r where r.courseId = ?1 and r.semesterId = ?2 order by r.matricNumber")
    List<Result> forCourse(UUID courseId, UUID semesterId);

    @Query("select r from Result r where r.studentId = ?1 and r.semesterId = ?2 order by r.courseCode")
    List<Result> forStudent(UUID studentId, UUID semesterId);

    @Query("select r from Result r where r.studentId = ?1 order by r.courseCode")
    List<Result> forStudent(UUID studentId);
}
