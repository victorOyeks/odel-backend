package com.odel.centre.controller;

import com.odel.centre.dto.CentreDtos.DeclineIn;
import com.odel.centre.entity.ChangeRequest;
import com.odel.centre.service.CentreAccess;
import com.odel.centre.service.CentreAccess.What;
import com.odel.centre.service.ProfileService;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** Centre profile change requests: the ODeL office's list with Approve / Decline (W-14, W-14b; backlog D7 B17), and Withdraw. */
@RestController
@RequestMapping("/api/v1/centre/change-requests")
public class ChangeRequestController {
    private final CentreAccess access;
    private final ProfileService profiles;

    public ChangeRequestController(CentreAccess access, ProfileService profiles) {
        this.access = access;
        this.profiles = profiles;
    }

    @GetMapping
    public Map<String, Object> list(CurrentUserArg.Holder cu, @RequestParam(required = false) String status, @RequestParam(required = false) UUID centreId) {
        if (centreId != null) access.centre(cu.user(), centreId, What.READ);
        else access.requireAdmin(cu.user());
        return profiles.list(status, centreId);
    }

    @PostMapping("/{id}/withdraw")
    public Map<String, Object> withdraw(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        ChangeRequest r = profiles.get(id);
        access.centre(cu.user(), r.getCentreId(), What.WRITE);
        return profiles.withdraw(r, access.actor(cu.user()), cu.user().activeRole() == Role.ODEL_ADMIN);
    }

    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        access.requireAdmin(cu.user());
        return profiles.approve(profiles.get(id), access.actor(cu.user()));
    }

    @PostMapping("/{id}/decline")
    public Map<String, Object> decline(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody DeclineIn in) {
        access.requireAdmin(cu.user());
        return profiles.decline(profiles.get(id), in, access.actor(cu.user()));
    }
}
