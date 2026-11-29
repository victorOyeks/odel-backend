package com.odel.results.repository;

import com.odel.results.entity.SheetEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SheetEventRepository extends JpaRepository<SheetEvent, UUID> {
    @Query("select x from SheetEvent x where x.id = ?1")
    Optional<SheetEvent> findInTenant(UUID id);

    @Query("select e from SheetEvent e where e.sheetId = ?1 order by e.at")
    List<SheetEvent> forSheet(UUID sheetId);

    @Query("select e from SheetEvent e where e.sheetId in ?1 order by e.at")
    List<SheetEvent> forSheets(Collection<UUID> sheetIds);
}
