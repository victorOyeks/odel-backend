package com.odel.cbt.repository;

import com.odel.cbt.entity.Sitting;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SittingRepository extends JpaRepository<Sitting, UUID> {
    @Query("select s from Sitting s where s.id = ?1")
    Optional<Sitting> findInTenant(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Sitting s where s.id = ?1")
    Optional<Sitting> lock(UUID id);

    @Query("select s from Sitting s where s.slotId = ?1 order by s.centreName, s.roomLetter")
    List<Sitting> forSlot(UUID slotId);

    @Query("select s from Sitting s where s.slotId in ?1 order by s.centreName, s.roomLetter")
    List<Sitting> forSlots(Collection<UUID> slotIds);

    @Query("select s from Sitting s where s.slotId = ?1 and s.centreId = ?2 order by s.roomLetter")
    List<Sitting> forSlotCentre(UUID slotId, UUID centreId);

    @Query("select s from Sitting s where s.roomId = ?1")
    List<Sitting> forRoom(UUID roomId);

    @Query("select s from Sitting s where s.roomId in ?1 and s.slotId in ?2")
    List<Sitting> forRoomsInSlots(Collection<UUID> roomIds, Collection<UUID> slotIds);
}
