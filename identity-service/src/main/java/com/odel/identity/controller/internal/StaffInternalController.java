package com.odel.identity.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.common.audit.AuditService;
import com.odel.identity.dto.StaffDtos.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.odel.identity.dto.StaffDtos.StaffMember;
import com.odel.identity.dto.StaffDtos.StaffSummary;
import com.odel.identity.service.PeopleService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Staff for other services (academic-service's staffing and checklist). X-Internal-Key; university in X-Odel-Tenant-Id. */
@RestController
@RequestMapping("/internal/staff")
public class StaffInternalController {
    private final PeopleService people;

    public StaffInternalController(PeopleService people) {
        this.people = people;
    }

    @GetMapping
    public List<StaffMember> staff(@RequestParam(required = false) String role) {
        TenantContext.require();
        return people.staffList(role == null || role.isBlank() ? null : role);
    }

    /** academic-service: a centre's coordinator changed; each person's Centre coordinator roles follow (one per centre). */
    @PutMapping("/centre-coordinators")
    public ResponseEntity<Void> coordinators(@RequestBody CoordinatorSyncIn in) {
        java.util.UUID tenant = TenantContext.require();
        ActorIn a = in.actor();
        people.applyCoordinators(in.items(), a == null ? new AuditService.Actor(null, tenant, "System", null) : new AuditService.Actor(a.userId(), tenant, a.name(), a.role()));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/summary")
    public StaffSummary summary() {
        TenantContext.require();
        return people.summary();
    }
}
