package com.odel.academic.controller;

import com.odel.academic.client.IdentityClient;
import com.odel.academic.dto.CloseDtos.*;
import com.odel.academic.service.SemesterCloseService;
import com.odel.academic.service.SemesterOpenService;
import com.odel.common.security.CurrentUserArg;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** B11 close the semester (checklist → preview → confirm), open the 2nd semester, and the staff's read-only notice. */
@RestController
@RequestMapping("/api/v1/academic")
public class SemesterCloseController {
    private final SemesterCloseService closing;
    private final SemesterOpenService opening;
    private final IdentityClient identity;

    public SemesterCloseController(SemesterCloseService closing, SemesterOpenService opening, IdentityClient identity) {
        this.closing = closing;
        this.opening = opening;
        this.identity = identity;
    }

    @GetMapping("/semesters/{id}/close-check")
    public CloseCheck closeCheck(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Guard.closeRead(cu.user());
        return closing.check(id);
    }

    /** ?preview=true answers what the close will do (management may look); otherwise closes, with {"confirm":true}. */
    @PostMapping("/semesters/{id}/close")
    public CloseResult close(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(defaultValue = "false") boolean preview,
                             @RequestBody(required = false) CloseIn body) {
        if (preview) {
            Guard.closeRead(cu.user());
        } else {
            Guard.closeWrite(cu.user());
        }
        return closing.close(id, preview, body, identity.actor(cu.user()));
    }

    @GetMapping("/semesters/{id}/open")
    public OpenView openForm(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Guard.closeRead(cu.user());
        return opening.form(id);
    }

    @PostMapping("/semesters/{id}/open")
    public OpenView open(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) OpenIn body) {
        Guard.closeWrite(cu.user());
        return opening.open(id, body, identity.actor(cu.user()));
    }

    /** Any staff member: the newest closed semester of the active session, as a read-only notice (semester null when none). */
    @GetMapping("/close-notice")
    public CloseNotice notice(CurrentUserArg.Holder cu) {
        Guard.staff(cu.user());
        return closing.notice();
    }
}
