package com.odel.cbt.repository;

import com.odel.cbt.entity.HallComputer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HallComputerRepository extends JpaRepository<HallComputer, UUID> {
    @Query("select c from HallComputer c where c.id = ?1")
    Optional<HallComputer> findInTenant(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HallComputer c where c.id = ?1")
    Optional<HallComputer> lock(UUID id);

    @Query("select c from HallComputer c where c.secretHash = ?1")
    Optional<HallComputer> bySecret(String secretHash);

    /** The room's computers that are not removed (run-out ones included: the console shows them). */
    @Query("select c from HallComputer c where c.roomId = ?1 and c.removedAt is null order by c.enrolledAt")
    List<HallComputer> forRoom(UUID roomId);
}
