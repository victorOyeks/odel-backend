package com.odel.live.repository;

import com.odel.live.entity.Participant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ParticipantRepository extends JpaRepository<Participant, UUID> {
    @Query("select p from Participant p where p.id = ?1")
    Optional<Participant> findInTenant(UUID id);

    @Query("select p from Participant p where p.classId = ?1 order by p.displayName")
    List<Participant> forClass(UUID classId);

    @Modifying
    @Query("delete from Participant p where p.classId = ?1")
    void deleteForClass(UUID classId);
}
