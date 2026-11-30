package com.odel.support.repository;

import com.odel.support.entity.ForumThread;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForumThreadRepository extends JpaRepository<ForumThread, UUID> {
    @Query("select x from ForumThread x where x.id = ?1")
    Optional<ForumThread> findInTenant(UUID id);

    /**
     * A forum's threads, pinned first then the latest activity. withHidden: moderators see hidden threads; filter: ALL,
     * UNANSWERED (no reply yet), PINNED, MINE (author), REPORTED (a post with an open report).
     */
    @Query("""
            select x from ForumThread x where x.forumId = :forumId
              and (:withHidden = true or x.hidden = false)
              and (:filter <> 'UNANSWERED' or x.replyCount = 0)
              and (:filter <> 'PINNED' or x.pinned = true)
              and (:filter <> 'MINE' or x.authorId = :userId)
              and (:filter <> 'REPORTED' or exists (select r.id from ForumReport r, ForumPost p
                    where r.postId = p.id and p.threadId = x.id and r.status = com.odel.support.entity.ForumReport.Status.OPEN))
              and (:q is null or lower(x.title) like :q)
            order by x.pinned desc, x.lastPostAt desc""")
    Page<ForumThread> list(UUID forumId, boolean withHidden, String filter, UUID userId, String q, Pageable page);

    @Query("select x from ForumThread x where x.id in ?1")
    List<ForumThread> byIds(Collection<UUID> ids);

    /** Per forum: threads, unanswered and pinned (one query for a whole list of forums). */
    @Query("""
            select x.forumId, count(x), sum(case when x.replyCount = 0 then 1 else 0 end), sum(case when x.pinned = true then 1 else 0 end)
            from ForumThread x where x.forumId in ?1 and x.hidden = false group by x.forumId""")
    List<Object[]> counts(Collection<UUID> forumIds);
}
