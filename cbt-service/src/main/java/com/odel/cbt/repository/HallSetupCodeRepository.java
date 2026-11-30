package com.odel.cbt.repository;

import com.odel.cbt.entity.HallSetupCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface HallSetupCodeRepository extends JpaRepository<HallSetupCode, UUID> {
    @Query("select c from HallSetupCode c where c.roomId = ?1 and c.codeHash = ?2")
    List<HallSetupCode> byHash(UUID roomId, String codeHash);
}
