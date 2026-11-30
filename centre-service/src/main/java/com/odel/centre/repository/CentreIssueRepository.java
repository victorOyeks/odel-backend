package com.odel.centre.repository;

import com.odel.centre.entity.CentreIssue;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups by id go through findInTenant: the inherited findById skips the @TenantId filter. */
public interface CentreIssueRepository extends JpaRepository<CentreIssue, UUID> {
    @Query("select i from CentreIssue i where i.id = ?1")
    Optional<CentreIssue> findInTenant(UUID id);

    /** CT-03 and CT-05: issues of the given centres in the given statuses (affecting exams only, when asked), newest first. */
    @Query("""
            select i from CentreIssue i where i.centreId in ?1 and i.status in ?2 and (?3 = false or i.affectsExams = true)
              and (lower(i.title) like ?4 or lower(i.centreName) like ?4)
            order by i.createdAt desc""")
    Page<CentreIssue> search(Collection<UUID> centreIds, Collection<String> statuses, boolean examsOnly, String pattern, Pageable page);

    @Query("select i.status, count(i) from CentreIssue i where i.centreId in ?1 group by i.status")
    List<Object[]> countByStatus(Collection<UUID> centreIds);
}
