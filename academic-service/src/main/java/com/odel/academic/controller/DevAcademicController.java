package com.odel.academic.controller;

import com.odel.academic.entity.Promotion;
import com.odel.academic.repository.PromotionRepository;
import com.odel.common.ApiException;
import com.odel.common.security.Access;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** Dev profile only (B11 e2e): move a promotion back in time, to show an undo after 24 hours is refused. */
@RestController
@RequestMapping("/api/v1/dev/academic")
@Profile("dev")
public class DevAcademicController {
    public record BackdateIn(Integer hours) {}

    private final PromotionRepository promotions;

    public DevAcademicController(PromotionRepository promotions) {
        this.promotions = promotions;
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
