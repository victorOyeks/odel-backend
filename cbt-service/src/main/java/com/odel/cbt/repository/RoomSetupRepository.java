package com.odel.cbt.repository;

import com.odel.cbt.entity.RoomSetup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoomSetupRepository extends JpaRepository<RoomSetup, UUID> {
    @Query("select r from RoomSetup r where r.roomId = ?1")
    Optional<RoomSetup> findInTenant(UUID roomId);

    @Query("select r from RoomSetup r where r.roomId in ?1")
    List<RoomSetup> forRooms(Collection<UUID> roomIds);

    @Query("select r from RoomSetup r where r.hallKey = ?1")
    Optional<RoomSetup> byHallKey(String hallKey);
}
