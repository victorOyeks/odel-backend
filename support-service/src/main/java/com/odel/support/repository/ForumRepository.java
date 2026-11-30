package com.odel.support.repository;

import com.odel.support.entity.Forum;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForumRepository extends JpaRepository<Forum, UUID> {
    @Query("select x from Forum x where x.id = ?1")
    Optional<Forum> findInTenant(UUID id);

    @Query("select x from Forum x where x.semesterId = ?1 and x.courseId in ?2")
    List<Forum> forCourses(UUID semesterId, Collection<UUID> courseIds);

    @Query("""
            select x from Forum x where x.semesterId = :semesterId
              and (:q is null or lower(x.courseCode) like :q or lower(x.courseTitle) like :q)
            order by x.courseCode""")
    Page<Forum> inSemester(UUID semesterId, String q, Pageable page);
}
