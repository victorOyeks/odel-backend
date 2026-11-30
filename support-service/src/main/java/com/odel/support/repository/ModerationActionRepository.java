package com.odel.support.repository;

import com.odel.support.entity.ModerationAction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ModerationActionRepository extends JpaRepository<ModerationAction, UUID> {
    @Query("select x from ModerationAction x where x.createdAt >= ?1 and x.action <> 'RESTORED' order by x.createdAt desc")
    Page<ModerationAction> since(Instant since, Pageable page);

    /** Hides and warnings per author since a time (one query for a page of conduct rows). */
    @Query("select x.authorId, count(x) from ModerationAction x where x.authorId in ?1 and x.createdAt >= ?2 and x.action <> 'RESTORED' group by x.authorId")
    List<Object[]> countsByAuthor(Collection<UUID> authorIds, Instant since);
}
