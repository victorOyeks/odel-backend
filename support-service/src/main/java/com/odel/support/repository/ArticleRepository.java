package com.odel.support.repository;

import com.odel.support.entity.Article;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

/** The editor's own articles (the current university's, or on the console the platform-wide ones): tenant-filtered. */
public interface ArticleRepository extends JpaRepository<Article, UUID> {
    @Query("select x from Article x where x.id = ?1")
    Optional<Article> findInTenant(UUID id);

    @Query("""
            select x from Article x where (:status = '' or cast(x.status as String) = :status)
              and (lower(x.title) like :q or lower(x.searchWords) like :q)
            order by x.updatedAt desc""")
    Page<Article> manage(String status, String q, Pageable page);
}
