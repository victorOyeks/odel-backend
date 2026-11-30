package com.odel.centre.repository;

import com.odel.centre.entity.Note;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface NoteRepository extends JpaRepository<Note, UUID> {
    @Query("select x from Note x where x.studentId = ?1 order by x.createdAt desc")
    List<Note> forStudent(UUID studentId);
}
