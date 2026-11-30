package com.odel.cbt.repository;

import com.odel.cbt.entity.RoomCheck;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only (the inherited findById skips @TenantId). */
public interface RoomCheckRepository extends JpaRepository<RoomCheck, UUID> {
    @Query("select c from RoomCheck c where c.roomId = ?1 order by c.checkedOn desc, c.createdAt desc")
    List<RoomCheck> forRoom(UUID roomId);

    @Query("select c from RoomCheck c where c.roomId in ?1 order by c.checkedOn desc, c.createdAt desc")
    List<RoomCheck> forRooms(Collection<UUID> roomIds);
}
