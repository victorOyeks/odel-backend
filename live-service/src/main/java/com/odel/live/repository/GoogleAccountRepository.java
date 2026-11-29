package com.odel.live.repository;

import com.odel.live.entity.GoogleAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface GoogleAccountRepository extends JpaRepository<GoogleAccount, UUID> {
    @Query("select a from GoogleAccount a where a.userId = ?1")
    Optional<GoogleAccount> forUser(UUID userId);
}
