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
public interface ExamRepository extends JpaRepository<Exam, UUID> {
    @Query("select x from Exam x where x.id = ?1")
    Optional<Exam> findInTenant(UUID id);

    @Query("select e from Exam e where e.semesterId = ?1 order by e.courseCode")
    List<Exam> forSemester(UUID semesterId);

    /** B10: the semester's online proctored exams that are published (or further on). */
    @Query("""
            select e from Exam e where e.semesterId = ?1 and e.onlineProctored = true
              and e.status <> com.odel.exam.entity.Exam.Status.DRAFT order by e.opensAt, e.courseCode""")
    List<Exam> onlineForSemester(UUID semesterId);

    /** B10: every online proctored exam of the semester, drafts too (the exam officer's picker). */
    @Query("select e from Exam e where e.semesterId = ?1 and e.onlineProctored = true order by e.opensAt, e.courseCode")
    List<Exam> allOnlineForSemester(UUID semesterId);

    @Query("select e from Exam e where e.courseId = ?1 and e.semesterId = ?2")
    Optional<Exam> forCourse(UUID courseId, UUID semesterId);
}
