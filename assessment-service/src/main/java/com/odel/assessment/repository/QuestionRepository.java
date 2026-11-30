package com.odel.assessment.repository;

import com.odel.assessment.entity.Question;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface QuestionRepository extends JpaRepository<Question, UUID> {
    @Query("select x from Question x where x.id = ?1")
    Optional<Question> findInTenant(UUID id);

    @Query("select x from Question x where x.id in ?1")
    List<Question> findAllInTenant(Collection<UUID> ids);

    /** The bank, newest first. like: "%stack%" or "" for every question; type null for every type; topic "" for every topic. */
    @Query("""
            select x from Question x where x.courseId = ?1 and x.deleted = false
              and (?2 = '' or lower(x.text) like ?2)
              and (?3 is null or x.type = ?3)
              and (?4 = '' or lower(x.topic) = ?4)
            order by x.createdAt desc""")
    Page<Question> bank(UUID courseId, String like, Question.Type type, String topic, Pageable page);
}
