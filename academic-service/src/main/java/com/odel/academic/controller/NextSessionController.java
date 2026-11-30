package com.odel.academic.controller;

import com.odel.academic.client.IdentityClient;
import com.odel.academic.dto.NextSessionDtos.*;
import com.odel.academic.service.NextSessionService;
import com.odel.common.security.CurrentUserArg;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** B11 start the next session: dates → copy review → promotion preview → confirm; undo within 24 hours. */
@RestController
@RequestMapping("/api/v1/academic")
public class NextSessionController {
    private final NextSessionService next;
    private final IdentityClient identity;

    public NextSessionController(NextSessionService next, IdentityClient identity) {
        this.next = next;
        this.identity = identity;
    }

    @GetMapping("/sessions/next")
    public NextView form(CurrentUserArg.Holder cu) {
        Guard.closeRead(cu.user());
        return next.form();
    }

    @PostMapping("/sessions/next")
    public NextView create(CurrentUserArg.Holder cu, @RequestBody NextIn body) {
        Guard.closeWrite(cu.user());
        return next.create(body, identity.actor(cu.user()));
    }

    @GetMapping("/sessions/{id}/copy-review")
    public CopyReview copyReview(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Guard.closeRead(cu.user());
        return next.copyReview(id);
    }

    @GetMapping("/sessions/{id}/promotion")
    public PromotionPreview promotion(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "25") int size) {
        Guard.closeRead(cu.user());
        return next.promotion(id, page, size);
    }

    @PostMapping("/sessions/{id}/start")
    public StartResult start(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ConfirmIn body) {
        Guard.closeWrite(cu.user());
        return next.start(id, body, identity.actor(cu.user()));
    }

    @PostMapping("/promotions/{id}/undo")
    public AppliedView undo(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ConfirmIn body) {
        Guard.closeWrite(cu.user());
        return next.undo(id, body, identity.actor(cu.user()));
    }
}
