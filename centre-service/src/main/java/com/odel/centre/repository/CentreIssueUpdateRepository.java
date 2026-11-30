package com.odel.centre.repository;

import com.odel.centre.entity.CentreIssueUpdate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface CentreIssueUpdateRepository extends JpaRepository<CentreIssueUpdate, UUID> {
    @Query("select u from CentreIssueUpdate u where u.issueId = ?1 order by u.at, u.id")
    List<CentreIssueUpdate> forIssue(UUID issueId);
}
