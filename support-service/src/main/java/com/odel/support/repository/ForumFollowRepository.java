package com.odel.support.repository;

import com.odel.support.entity.ForumFollow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForumFollowRepository extends JpaRepository<ForumFollow, UUID> {
    @Query("select x from ForumFollow x where x.threadId = ?1")
    List<ForumFollow> forThread(UUID threadId);

    @Query("select x from ForumFollow x where x.threadId = ?1 and x.userId = ?2")
    Optional<ForumFollow> find(UUID threadId, UUID userId);
}
