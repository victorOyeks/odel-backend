package com.odel.exam.repository;

import com.odel.exam.entity.ProctorSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ProctorSnapshotRepository extends JpaRepository<ProctorSnapshot, UUID> {
    @Query("select p from ProctorSnapshot p where p.sittingId = ?1 order by p.takenAt")
    List<ProctorSnapshot> forSitting(UUID sittingId);

    boolean existsByFileKey(String fileKey);

    @Query("select p.takenAt from ProctorSnapshot p where p.sittingId = ?1 order by p.takenAt")
    List<Instant> takenTimes(UUID sittingId);
}
