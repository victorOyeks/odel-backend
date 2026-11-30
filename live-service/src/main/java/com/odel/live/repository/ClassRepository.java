package com.odel.live.repository;

import com.odel.live.entity.LiveClass;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClassRepository extends JpaRepository<LiveClass, UUID> {
    @Query("select c from LiveClass c where c.id = ?1")
    Optional<LiveClass> findInTenant(UUID id);

    @Query("select c from LiveClass c where c.seriesId = ?1 order by c.number")
    List<LiveClass> inSeries(UUID seriesId);

    @Query("select c from LiveClass c where c.semesterId = ?1 and c.courseId in ?2 order by c.startsAt")
    List<LiveClass> forCourses(UUID semesterId, Collection<UUID> courseIds);

    @Query("select c from LiveClass c where c.semesterId = ?1 order by c.startsAt")
    List<LiveClass> forSemester(UUID semesterId);

    /** B11: the semester's scheduled classes that start after the close. */
    @Query("select c from LiveClass c where c.semesterId = ?1 and c.startsAt > ?2 and c.status = com.odel.live.entity.LiveClass.Status.SCHEDULED order by c.startsAt")
    List<LiveClass> scheduledAfter(UUID semesterId, Instant after);

    /** Scheduled classes that overlap [from, to) for this host or this course (the clash check). */
    @Query("""
            select c from LiveClass c where c.status = com.odel.live.entity.LiveClass.Status.SCHEDULED and c.startsAt < ?2 and c.endsAt > ?1
              and (c.hostUserId = ?3 or c.courseId = ?4) order by c.startsAt""")
    List<LiveClass> overlapping(Instant from, Instant to, UUID hostUserId, UUID courseId);

    @Query("select c from LiveClass c where c.courseId in ?1 and c.startsAt < ?3 and c.endsAt > ?2 order by c.startsAt")
    List<LiveClass> forCoursesBetween(Collection<UUID> courseIds, Instant from, Instant to);
}
