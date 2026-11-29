package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.ChangeDtos.*;
import com.odel.results.dto.SheetDtos.UploadLink;
import com.odel.results.dto.SheetDtos.UploadLinkIn;
import com.odel.results.service.ChangeService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** RS-07b, RS-11 … RS-11d: change requests after submission. */
@RestController
@RequestMapping("/api/v1/results/changes")
public class ChangeController {
    private final ChangeService changes;

    public ChangeController(ChangeService changes) {
        this.changes = changes;
    }

    @GetMapping
    public ChangeList list(CurrentUserArg.Holder cu, @RequestParam(required = false) String status, @RequestParam(required = false) UUID semesterId) {
        return changes.list(cu.user(), status, semesterId);
    }

    @PostMapping("/evidence-link")
    public UploadLink evidence(CurrentUserArg.Holder cu, @RequestBody UploadLinkIn in) {
        return changes.evidenceLink(cu.user(), in);
    }

    @PostMapping("/{id}/approve")
    public ChangeView approve(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return changes.approve(cu.user(), id);
    }

    @PostMapping("/{id}/sign-off")
    public ChangeView signOff(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return changes.signOff(cu.user(), id);
    }

    @PostMapping("/{id}/decline")
    public ChangeView decline(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody DeclineIn in) {
        return changes.decline(cu.user(), id, in);
    }
}
