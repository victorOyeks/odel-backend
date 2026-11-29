package com.odel.results.repository;

import com.odel.results.entity.Settings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface SettingsRepository extends JpaRepository<Settings, UUID> {
    @Query("select x from Settings x where x.id = ?1")
    Optional<Settings> findInTenant(UUID id);

    @Query("select x from Settings x")
    List<Settings> current();
}
