package com.odel.support.repository;

import com.odel.support.entity.ForumReport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForumReportRepository extends JpaRepository<ForumReport, UUID> {
    @Query("select x from ForumReport x where x.postId = ?1 and x.reporterId = ?2")
    Optional<ForumReport> byReporter(UUID postId, UUID reporterId);

    /** Reported posts of a forum with an open (or decided) report, newest report first: post id, reports, first reported at. */
    @Query("""
            select x.postId, count(x), min(x.createdAt), max(x.outcome) from ForumReport x
            where x.forumId = ?1 and x.status = ?2 group by x.postId order by min(x.createdAt) desc""")
    List<Object[]> reportedPosts(UUID forumId, ForumReport.Status status);

    @Query("select x from ForumReport x where x.postId in ?1 order by x.createdAt")
    List<ForumReport> forPosts(Collection<UUID> postIds);

    @Query("select x.forumId, count(distinct x.postId) from ForumReport x where x.forumId in ?1 and x.status = com.odel.support.entity.ForumReport.Status.OPEN group by x.forumId")
    List<Object[]> openCounts(Collection<UUID> forumIds);

    @Query("select x.postId from ForumReport x where x.reporterId = ?1 and x.postId in ?2")
    List<UUID> reportedBy(UUID reporterId, Collection<UUID> postIds);

    @Modifying
    @Query("""
            update ForumReport x set x.status = com.odel.support.entity.ForumReport.Status.DONE, x.outcome = ?2, x.decidedBy = ?3, x.decidedAt = ?4
            where x.postId = ?1 and x.status = com.odel.support.entity.ForumReport.Status.OPEN""")
    int close(UUID postId, String outcome, String decidedBy, Instant at);
}
