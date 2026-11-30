package com.odel.centre.repository;

import com.odel.centre.entity.SessionStudent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface SessionStudentRepository extends JpaRepository<SessionStudent, UUID> {
    @Query("select x from SessionStudent x where x.sessionId = ?1 order by lower(x.fullName)")
    List<SessionStudent> forSession(UUID sessionId);

    @Query("select x from SessionStudent x where x.sessionId in ?1")
    List<SessionStudent> forSessions(Collection<UUID> sessionIds);

    @Query("select x from SessionStudent x where x.sessionId = ?1 and x.studentId = ?2")
    Optional<SessionStudent> one(UUID sessionId, UUID studentId);

    @Query("select x from SessionStudent x where x.studentId = ?1")
    List<SessionStudent> forStudent(UUID studentId);

    @Query("select x from SessionStudent x where x.markedAt >= ?1 and x.mark is not null order by x.markedAt")
    List<SessionStudent> markedSince(Instant since, org.springframework.data.domain.Pageable page);
}
