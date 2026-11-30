package com.odel.support.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Facilitator groups (FG-01 … FG-04). */
public final class GroupDtos {
    private GroupDtos() {}

    public record CourseView(UUID id, String code, String title) {}

    public record CentreView(UUID id, String name) {}

    public record GroupView(CourseView course, CentreView centre, int students, Integer inactive, boolean activityAvailable) {}

    public record Groups(List<GroupView> items, Instant computedAt) {}

    public record Member(
            UUID studentId,
            String matricNumber,
            String fullName,
            Instant lastActiveAt,
            String lastActiveLabel,
            Boolean inactive,
            Integer daysInactive) {}

    public record Members(
            List<Member> items,
            int page,
            int size,
            long total,
            Map<String, Integer> counts,
            boolean activityAvailable,
            Instant computedAt,
            String emptyMessage) {}

    public record MessageIn(String to, List<UUID> studentIds, String subject, String body) {}

    public record SentRow(
            UUID id,
            CourseView course,
            CentreView centre,
            String subject,
            String audience,
            int count,
            String sentBy,
            Instant sentAt,
            String sentLabel) {}
}
