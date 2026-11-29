package com.odel.results.repository;

import com.odel.results.entity.CaUpload;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface CaUploadRepository extends JpaRepository<CaUpload, UUID> {
    @Query("select x from CaUpload x where x.id = ?1")
    Optional<CaUpload> findInTenant(UUID id);

}
