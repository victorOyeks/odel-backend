package com.odel.centre.repository;

import com.odel.centre.entity.AttendanceCorrection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface AttendanceCorrectionRepository extends JpaRepository<AttendanceCorrection, UUID> {
    @Query("select x from AttendanceCorrection x where x.sessionId = ?1 order by x.at desc")
    List<AttendanceCorrection> forSession(UUID sessionId);
}
