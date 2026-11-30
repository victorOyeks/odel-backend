package com.odel.exam.repository;

import com.odel.exam.entity.ProctorEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface ProctorEventRepository extends JpaRepository<ProctorEvent, UUID> {
    @Query("select e from ProctorEvent e where e.sittingId = ?1 order by e.at, e.id")
    List<ProctorEvent> forSitting(UUID sittingId);
}
