package com.odel.support.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The help centre (H-01 … H-03) and its editors (FQ-01, FQ-02). */
public final class HelpDtos {
    private HelpDtos() {}

    public record Helpful(long yes, long no) {}

    /** A list row. status, audience, helpful and updatedBy are filled only on the editors' list. */
    public record ArticleRow(
            UUID id,
            String title,
            String summary,
            String category,
            String categoryLabel,
            String scope,
            String status,
            String audience,
            Helpful helpful,
            String updatedBy,
            Instant updatedAt,
            String updatedLabel) {}

    public record ArticleView(
            UUID id,
            String title,
            String body,
            String category,
            String categoryLabel,
            String audience,
            String scope,
            String status,
            String searchWords,
            Instant updatedAt,
            String updatedLabel,
            Helpful helpful,
            Boolean myVote,
            String message) {}

    public record SearchPage(List<ArticleRow> items, int page, int size, long total, boolean noAnswer) {}

    public record ArticleIn(
            String title,
            String body,
            String category,
            String audience,
            String searchWords,
            Boolean publish) {}

    public record VoteIn(Boolean helpful) {}

    public record VoteResult(Helpful helpful, Boolean myVote, String message) {}

    public record NoAnswer(String query, int searches, Instant lastAt) {}
}
