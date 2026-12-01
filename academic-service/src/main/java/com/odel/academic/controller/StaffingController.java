package com.odel.academic.controller;

import com.odel.academic.dto.StaffingDtos.*;
import com.odel.academic.service.CoordinatorService;
import com.odel.academic.service.StaffingService;
import com.odel.academic.client.IdentityClient;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** W-16 … W-16e Staffing. */
@RestController
@RequestMapping("/api/v1/academic")
public class StaffingController {
    private final StaffingService staffing;
    private final IdentityClient identity;
    private final CoordinatorService coordinators;

    public StaffingController(StaffingService staffing, IdentityClient identity, CoordinatorService coordinators) {
        this.staffing = staffing;
        this.coordinators = coordinators;
        this.identity = identity;
    }

    @GetMapping("/staffing")
    public View view(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID sessionId) {
        Guard.read(cu.user());
        return staffing.view(sessionId);
    }

    @PutMapping("/staffing/courses/{courseId}")
    public CourseRow course(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @RequestBody CourseStaffIn body) {
        Guard.staffingWrite(cu.user());
        return staffing.setCourse(courseId, body, identity.actor(cu.user()));
    }

    @PutMapping("/staffing/centres/{centreId}")
    public CentreRow centre(CurrentUserArg.Holder cu, @PathVariable UUID centreId, @RequestBody CentreStaffIn body) {
        Guard.staffingWrite(cu.user());
        return staffing.setCentre(centreId, body, identity.actor(cu.user()));
    }

    /** Before saving a centre's coordinator: who is replaced, and the warning when they already run another centre. */
    @GetMapping("/staffing/centres/{centreId}/check")
    public CoordinatorCheck checkCentre(CurrentUserArg.Holder cu, @PathVariable UUID centreId, @RequestParam UUID coordinatorId,
                                        @RequestParam(required = false) UUID sessionId) {
        Guard.staffingWrite(cu.user());
        return coordinators.checkCentre(centreId, coordinatorId, sessionId);
    }

    /** People & roles → Edit roles: the person would coordinate exactly these centres. */
    @PostMapping("/staffing/coordinators/check")
    public CoordinatorCheck checkCoordinator(CurrentUserArg.Holder cu, @RequestBody CoordinatorsCheckIn body) {
        Guard.write(cu.user());
        if (body == null || body.userId() == null) throw com.odel.common.ApiException.badRequest("invalid", "Choose a person.");
        return coordinators.check(body.userId(), body.centreIds() == null ? List.of() : body.centreIds(), body.sessionId());
    }

    /** The signed-in coordinator's centres (the centre switcher on her lists); empty for everyone else. */
    @GetMapping("/staffing/my-centres")
    public MyCentres myCentres(CurrentUserArg.Holder cu) {
        Guard.staff(cu.user());
        return coordinators.mine(cu.user().userId());
    }

    @PostMapping("/staffing/copy")
    public CopyResult copy(CurrentUserArg.Holder cu, @RequestBody(required = false) CopyIn body) {
        Guard.write(cu.user());
        return staffing.copy(body == null ? new CopyIn(null, null) : body, identity.actor(cu.user()));
    }

    @GetMapping(value = "/staff-options", params = "roles")
    public Map<String, Map<String, List<Option>>> optionsByRole(CurrentUserArg.Holder cu, @RequestParam String roles, @RequestParam(required = false) UUID departmentId) {
        Guard.read(cu.user());
        return Map.of("byRole", staffing.optionsByRole(roles, departmentId));
    }

    @GetMapping("/staff-options")
    public Map<String, List<Option>> options(CurrentUserArg.Holder cu, @RequestParam String role, @RequestParam(required = false) UUID departmentId) {
        Guard.read(cu.user());
        return Map.of("items", staffing.options(role, departmentId));
    }
}
