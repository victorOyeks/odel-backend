package com.odel.centre.repository;

import com.odel.centre.entity.CheckInRefusal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface CheckInRefusalRepository extends JpaRepository<CheckInRefusal, UUID> {
    @Query("select x from CheckInRefusal x where x.sessionId = ?1 order by x.at desc")
    List<CheckInRefusal> forSession(UUID sessionId);
}
