package com.odel.cbt.repository;

import com.odel.cbt.entity.SeatFault;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only (the inherited findById skips @TenantId). */
public interface SeatFaultRepository extends JpaRepository<SeatFault, UUID> {
    @Query("select f from SeatFault f where f.roomId = ?1 order by f.reportedAt desc")
    List<SeatFault> forRoom(UUID roomId);

    @Query("select f from SeatFault f where f.roomId = ?1 and f.fixedAt is null order by f.seat")
    List<SeatFault> openForRoom(UUID roomId);
}
