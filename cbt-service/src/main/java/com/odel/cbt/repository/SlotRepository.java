package com.odel.cbt.repository;

import com.odel.cbt.entity.ExamSlot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SlotRepository extends JpaRepository<ExamSlot, UUID> {
    @Query("select s from ExamSlot s where s.id = ?1")
    Optional<ExamSlot> findInTenant(UUID id);

    @Query("select s from ExamSlot s where s.semesterId = ?1 order by s.startsAt")
    List<ExamSlot> forSemester(UUID semesterId);

    @Query("select s from ExamSlot s where s.examId = ?1 order by s.startsAt")
    List<ExamSlot> forExam(UUID examId);

    @Query("select s from ExamSlot s where s.id in ?1")
    List<ExamSlot> findAllInTenant(java.util.Collection<UUID> ids);

    /** Slots (not cancelled) overlapping [from, to). */
    @Query("select s from ExamSlot s where s.status <> com.odel.cbt.entity.ExamSlot.Status.CANCELLED and s.startsAt < ?2 and s.endsAt > ?1 order by s.startsAt")
    List<ExamSlot> overlapping(Instant from, Instant to);

    @Query("select s from ExamSlot s where s.status <> com.odel.cbt.entity.ExamSlot.Status.CANCELLED and s.startsAt < ?2 and s.endsAt > ?1 order by s.startsAt")
    List<ExamSlot> between(Instant from, Instant to);
}
