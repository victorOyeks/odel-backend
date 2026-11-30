package com.odel.tenant.repository;

import com.odel.tenant.entity.Tenant;

import com.odel.common.*;
import com.odel.common.tenancy.*;
import com.odel.common.security.*;
import com.odel.common.audit.*;
import com.odel.common.files.*;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantRepository extends JpaRepository<Tenant, UUID> {
    Optional<Tenant> findBySlug(String slug);
    Optional<Tenant> findByWebAddressIgnoreCase(String webAddress);
    boolean existsBySlug(String slug);
    boolean existsByWebAddressIgnoreCase(String webAddress);
    /** Names compare without case and with runs of spaces treated as one (QA ODEL-B0-002). */
    @org.springframework.data.jpa.repository.Query(value = "select * from tenants where lower(regexp_replace(trim(name), '\\s+', ' ', 'g')) = lower(:name) limit 1", nativeQuery = true)
    Optional<Tenant> findByNormalisedName(@org.springframework.data.repository.query.Param("name") String name);
    List<Tenant> findByKindOrderByCreatedAtDesc(Tenant.Kind kind);

    /** SA-01 search: universities whose name, short name or slug contains the words typed, in the chosen statuses, newest first. */
    @org.springframework.data.jpa.repository.Query("""
            select t from Tenant t
            where t.kind = com.odel.tenant.entity.Tenant.Kind.UNIVERSITY
              and t.status in :statuses
              and (lower(t.name) like :pattern or lower(t.shortName) like :pattern or lower(t.slug) like :pattern)
            order by t.createdAt desc""")
    org.springframework.data.domain.Page<Tenant> search(@org.springframework.data.repository.query.Param("pattern") String pattern,
                                                       @org.springframework.data.repository.query.Param("statuses") java.util.Collection<Tenant.Status> statuses,
                                                       org.springframework.data.domain.Pageable page);

    /** How many universities are in each status (the SA-01 chips). */
    @org.springframework.data.jpa.repository.Query("select t.status, count(t) from Tenant t where t.kind = com.odel.tenant.entity.Tenant.Kind.UNIVERSITY group by t.status")
    List<Object[]> countByStatus();
}
