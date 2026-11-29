package com.odel.cbt.repository;

import com.odel.cbt.entity.Candidate;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CandidateRepository extends JpaRepository<Candidate, UUID> {
    @Query("select c from Candidate c where c.id = ?1")
    Optional<Candidate> findInTenant(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Candidate c where c.id = ?1")
    Optional<Candidate> lock(UUID id);

    @Query("select c from Candidate c where c.slotId = ?1 order by c.matricNumber")
    List<Candidate> forSlot(UUID slotId);

    @Query("select c from Candidate c where c.slotId in ?1 order by c.matricNumber")
    List<Candidate> forSlots(Collection<UUID> slotIds);

    @Query("select c from Candidate c where c.slotId = ?1 and c.centreId = ?2 order by c.matricNumber")
    List<Candidate> forSlotCentre(UUID slotId, UUID centreId);

    @Query("select c from Candidate c where c.sittingId = ?1 order by c.seat")
    List<Candidate> forSitting(UUID sittingId);

    @Query("select c from Candidate c where c.sittingId in ?1")
    List<Candidate> forSittings(Collection<UUID> sittingIds);

    @Query("select c from Candidate c where c.studentId = ?1 order by c.createdAt")
    List<Candidate> forStudent(UUID studentId);

    @Query("select c from Candidate c where upper(c.matricNumber) = upper(?1) and c.status = com.odel.cbt.entity.Candidate.Status.BOOKED")
    List<Candidate> bookedByMatric(String matric);
}
