package com.odel.academic.controller.internal;

import com.odel.academic.dto.StaffingDtos.*;
import com.odel.academic.service.CoordinatorService;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * identity-service (People & roles → Edit roles, invitations): a person's Centre coordinator roles changed, so the staffing
 * follows. Answers the roles of everyone affected (the person, and anyone they replaced) for identity-service to write.
 * X-Internal-Key; university in X-Odel-Tenant-Id.
 */
@RestController
@RequestMapping("/internal/academic/staffing/coordinators")
public class CoordinatorInternalController {
    private final CoordinatorService coordinators;

    public CoordinatorInternalController(CoordinatorService coordinators) {
        this.coordinators = coordinators;
    }

    public record SetIn(String fullName, List<UUID> centreIds, ActorIn actor, Boolean sendNotice) {}

    @PutMapping("/users/{userId}")
    public CoordinatorMirror set(@PathVariable UUID userId, @RequestBody SetIn in) {
        UUID tenant = TenantContext.require();
        ActorIn a = in.actor();
        AuditService.Actor actor = a == null ? new AuditService.Actor(null, tenant, "System", null) : new AuditService.Actor(a.userId(), tenant, a.name(), a.role());
        return coordinators.setForUser(userId, in.fullName() == null ? "Staff member" : in.fullName(), in.centreIds(), !Boolean.FALSE.equals(in.sendNotice()), actor);
    }
}
