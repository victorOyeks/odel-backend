package com.odel.support.repository;

import com.odel.support.entity.ForumPost;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForumPostRepository extends JpaRepository<ForumPost, UUID> {
    @Query("select x from ForumPost x where x.id = ?1")
    Optional<ForumPost> findInTenant(UUID id);

    @Query("select x from ForumPost x where x.threadId = :threadId and (:withHidden = true or x.hidden = false) order by x.opening desc, x.createdAt")
    Page<ForumPost> inThread(UUID threadId, boolean withHidden, Pageable page);

    @Query("select x from ForumPost x where x.id in ?1")
    List<ForumPost> byIds(Collection<UUID> ids);
}
