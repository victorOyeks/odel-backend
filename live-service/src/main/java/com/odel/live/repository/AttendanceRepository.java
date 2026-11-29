package com.odel.live.repository;

import com.odel.live.entity.Attendance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceRepository extends JpaRepository<Attendance, UUID> {
    @Query("select a from Attendance a where a.classId = ?1 order by a.fullName")
    List<Attendance> forClass(UUID classId);

    @Query("select a from Attendance a where a.classId = ?1 and a.studentId = ?2")
    Optional<Attendance> one(UUID classId, UUID studentId);

    @Query("select a from Attendance a where a.classId in ?1")
    List<Attendance> forClasses(Collection<UUID> classIds);

    @Query("select a from Attendance a where a.studentId = ?1 and a.classId in ?2")
    List<Attendance> forStudent(UUID studentId, Collection<UUID> classIds);
}
