package com.odel.support.repository;

import com.odel.support.entity.GroupMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface GroupMessageRepository extends JpaRepository<GroupMessage, UUID> {
    @Query("select x from GroupMessage x where x.id = ?1")
    Optional<GroupMessage> findInTenant(UUID id);

    @Query("select x from GroupMessage x where (:senderId is null or x.senderId = :senderId) order by x.sentAt desc")
    Page<GroupMessage> sentBy(UUID senderId, Pageable page);
}
