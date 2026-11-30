package com.odel.support.repository;

import com.odel.support.entity.Ticket;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-filtered queries only; lookups by id go through findInTenant (the inherited findById skips the @TenantId filter). */
public interface TicketRepository extends JpaRepository<Ticket, UUID> {
    @Query("select x from Ticket x where x.id = ?1")
    Optional<Ticket> findInTenant(UUID id);

    @Query("select x from Ticket x where x.raisedById = ?1 and x.status in ?2 order by x.updatedAt desc")
    Page<Ticket> raisedBy(UUID userId, Collection<Ticket.Status> statuses, Pageable page);

    @Query("select count(x) from Ticket x where x.raisedById = ?1 and x.status in ?2")
    long countRaisedBy(UUID userId, Collection<Ticket.Status> statuses);

    /**
     * The staff queue. allCentres: every centre; levels and statuses as chosen; q ("%" for all) matches number, subject or name;
     * category "" for all;
     * assignee: only tickets assigned to that person; overdueOnly: only those whose clock ran out by now.
     */
    @Query("""
            select x from Ticket x
            where x.level in :levels and x.status in :statuses
              and (:allCentres = true or x.centreId in :centres)
              and (:category = '' or x.category = :category)
              and (:assignee is null or x.assignedToId = :assignee)
              and (:overdueOnly = false or (x.status = com.odel.support.entity.Ticket.Status.OPEN and x.dueAt <= :now))
              and (lower(x.subject) like :q or lower(x.raisedByName) like :q or concat('tk-', cast(x.number as String)) like :q)
            order by x.dueAt asc""")
    Page<Ticket> queue(Collection<Ticket.Level> levels, Collection<Ticket.Status> statuses, boolean allCentres, Collection<UUID> centres,
                       String category, UUID assignee, boolean overdueOnly, Instant now, String q, Pageable page);

    /** Counts for the queue chips, by status, for the same levels and centres. */
    @Query("""
            select x.status, count(x) from Ticket x
            where x.level in :levels and (:allCentres = true or x.centreId in :centres)
            group by x.status""")
    List<Object[]> countByStatus(Collection<Ticket.Level> levels, boolean allCentres, Collection<UUID> centres);

    @Query("""
            select count(x) from Ticket x
            where x.level in :levels and (:allCentres = true or x.centreId in :centres)
              and x.status = com.odel.support.entity.Ticket.Status.OPEN and x.dueAt <= :now""")
    long countOverdue(Collection<Ticket.Level> levels, boolean allCentres, Collection<UUID> centres, Instant now);

    @Query("""
            select count(x) from Ticket x
            where x.level in :levels and (:allCentres = true or x.centreId in :centres)
              and x.status <> com.odel.support.entity.Ticket.Status.CLOSED and x.assignedToId = :assignee""")
    long countAssigned(Collection<Ticket.Level> levels, boolean allCentres, Collection<UUID> centres, UUID assignee);

    /** The clock job: open tickets below the platform team whose time ran out, oldest first, a batch at a time. */
    @Query("""
            select x from Ticket x where x.status = com.odel.support.entity.Ticket.Status.OPEN
              and x.level <> com.odel.support.entity.Ticket.Level.PROVIDER and x.dueAt <= ?1 order by x.dueAt""")
    List<Ticket> overdue(Instant now, Pageable page);

    @Query("""
            select x from Ticket x where x.status = com.odel.support.entity.Ticket.Status.OPEN and x.dueWarned = false
              and x.dueAt > ?1 and x.dueAt <= ?2 order by x.dueAt""")
    List<Ticket> dueSoon(Instant now, Instant until, Pageable page);

    @Query("""
            select x from Ticket x where (x.status = com.odel.support.entity.Ticket.Status.RESOLVED and x.resolvedAt <= ?1)
              or (x.status = com.odel.support.entity.Ticket.Status.WAITING and x.pausedAt <= ?1) order by x.updatedAt""")
    List<Ticket> leftWaiting(Instant before, Pageable page);
}
