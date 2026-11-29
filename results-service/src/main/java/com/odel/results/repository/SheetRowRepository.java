package com.odel.results.repository;

import com.odel.results.entity.SheetRow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SheetRowRepository extends JpaRepository<SheetRow, UUID> {
    @Query("select x from SheetRow x where x.id = ?1")
    Optional<SheetRow> findInTenant(UUID id);

    @Query("select r from SheetRow r where r.sheetId = ?1 order by r.matricNumber")
    List<SheetRow> forSheet(UUID sheetId);

    @Query("select r from SheetRow r where r.sheetId in ?1")
    List<SheetRow> forSheets(Collection<UUID> sheetIds);

    @Query("select r from SheetRow r where r.studentId = ?1")
    List<SheetRow> forStudent(UUID studentId);

    @Query("select r from SheetRow r where r.studentId in ?1")
    List<SheetRow> forStudents(Collection<UUID> studentIds);

    @Query("select r from SheetRow r where r.sheetId = ?1 and r.studentId = ?2")
    Optional<SheetRow> find(UUID sheetId, UUID studentId);
}
