package com.odel.academic.controller;

import com.odel.academic.entity.Promotion;
import com.odel.academic.entity.Semester;
import com.odel.academic.repository.PromotionRepository;
import com.odel.academic.repository.SemesterRepository;
import com.odel.common.ApiException;
import com.odel.common.security.Access;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Dev profile only (B11 e2e): move a promotion back in time, to show an undo after 24 hours is refused; and mark a semester as
 * opened without closing the one before it, so the B2 journey can pay a 2nd-semester fee.
 */
@RestController
@RequestMapping("/api/v1/dev/academic")
@Profile("dev")
public class DevAcademicController {
    public record BackdateIn(Integer hours) {}

    private final PromotionRepository promotions;
    private final SemesterRepository semesters;

    public DevAcademicController(PromotionRepository promotions, SemesterRepository semesters) {
        this.promotions = promotions;
        this.semesters = semesters;
    }

    @PostMapping("/semesters/{id}/mark-opened")
    @Transactional
    public Map<String, Object> markOpened(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Access.require(cu.user(), Role.ODEL_ADMIN, Role.ODEL_DIRECTOR);
        Semester semester = semesters.findById(id).orElseThrow(ApiException::notFound);
        semester.setOpenedAt(Instant.now());
        semester.setOpenedByName("Dev");
        semesters.save(semester);
        return Map.of("openedAt", semester.getOpenedAt());
    }

    @PostMapping("/promotions/{id}/backdate")
    @Transactional
    public Map<String, Object> backdate(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody BackdateIn body) {
        Access.require(cu.user(), Role.ODEL_ADMIN, Role.ODEL_DIRECTOR);
        if (body == null || body.hours() == null || body.hours() < 1) {
            throw ApiException.badRequest("invalid", "Send hours (1 or more).");
        }
        Promotion promotion = promotions.findById(id).orElseThrow(ApiException::notFound);
        Duration back = Duration.ofHours(body.hours());
        promotion.setAppliedAt(promotion.getAppliedAt().minus(back));
        promotion.setUndoUntil(promotion.getUndoUntil().minus(back));
        promotions.save(promotion);
        return Map.of("appliedAt", promotion.getAppliedAt(), "undoUntil", promotion.getUndoUntil());
    }
}
