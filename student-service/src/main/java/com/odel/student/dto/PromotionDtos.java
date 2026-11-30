package com.odel.student.dto;

import java.util.List;
import java.util.UUID;

/** POST /internal/students/promotions (B11): academic-service moves students to their new level or status when a session starts. */
public final class PromotionDtos {
    private PromotionDtos() {}

    /** The student's level and status after the change (status ACTIVE, GRADUATED, ... as in Student.Status). */
    public record PromotionItem(UUID studentId, int level, String status) {}

    public record PromotionIn(List<PromotionItem> items, String reason, UUID actorUserId, String actorName) {}

    public record PromotionDone(int changed) {}
}
