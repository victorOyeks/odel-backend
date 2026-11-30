package com.odel.results.repository;

import com.odel.results.entity.TranscriptRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface TranscriptRepository extends JpaRepository<TranscriptRequest, UUID> {
    @Query("select t from TranscriptRequest t where t.id = ?1")
    Optional<TranscriptRequest> findInTenant(UUID id);

    @Query("select t from TranscriptRequest t where t.code = ?1")
    Optional<TranscriptRequest> byCode(String code);

    @Query("select t from TranscriptRequest t where t.studentId = ?1 order by t.createdAt desc")
    List<TranscriptRequest> forStudent(UUID studentId);

    /** RX-01: by status, matching the number, name or matric number, newest first. */
    @Query("""
            select t from TranscriptRequest t where t.status in ?1
              and (lower(t.number) like ?2 or lower(t.fullName) like ?2 or lower(t.matricNumber) like ?2)
            order by t.createdAt desc""")
    Page<TranscriptRequest> search(Collection<String> statuses, String pattern, Pageable page);

    @Query("select t.status, count(t) from TranscriptRequest t group by t.status")
    List<Object[]> countByStatus();

    @Query("select coalesce(max(t.seq), 0) from TranscriptRequest t")
    int lastSeq();
}
