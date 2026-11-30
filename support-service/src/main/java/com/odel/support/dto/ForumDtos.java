package com.odel.support.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Course forums (F-01 … F-04, FM-00 … FM-04). */
public final class ForumDtos {
    private ForumDtos() {}

    public record CourseView(UUID id, String code, String title) {}

    public record SemesterView(UUID id, String label) {}

    public record ForumCounts(long threads, long unanswered, Long reported, long pinned) {}

    public record ForumView(UUID id, CourseView course, SemesterView semester, String myRole, ForumCounts counts) {}

    public record Author(UUID id, String name, String role) {}

    public record ThreadView(
            UUID id,
            UUID forumId,
            String title,
            Author author,
            Integer week,
            int replies,
            boolean pinned,
            boolean locked,
            Boolean hidden,
            Boolean following,
            Instant lastReplyAt,
            String lastReplyLabel,
            Instant createdAt) {}

    public record PostView(
            UUID id,
            String body,
            Author author,
            boolean mine,
            boolean opening,
            Boolean hidden,
            String hiddenReason,
            boolean reportedByMe,
            Instant at,
            String atLabel) {}

    public record ThreadPage(ThreadView thread, List<PostView> posts, int page, int size, long total) {}

    public record ThreadIn(String title, String body, Integer week, Boolean pinned, Boolean locked) {}

    public record PostIn(String body) {}

    public record ThreadSettingsIn(Boolean pinned, Boolean locked) {}

    public record FollowView(boolean following, String message) {}

    public record ReportIn(String reason) {}

    public record ReasonIn(String reason) {}

    public record WarnIn(String message) {}

    public record ThreadRef(UUID id, String title) {}

    public record ReportedPost(
            PostView post,
            ThreadRef thread,
            long reports,
            List<String> reasons,
            Instant firstReportedAt,
            String status) {}

    public record ConductRow(
            Author student,
            String courseCode,
            UUID postId,
            String excerpt,
            String action,
            String reason,
            String by,
            Instant at,
            String atLabel,
            long timesThisMonth) {}

    public record Done(String message) {}
}
