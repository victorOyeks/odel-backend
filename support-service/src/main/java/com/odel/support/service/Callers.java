package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.CentreCoordinator;
import com.odel.support.dto.PeerDtos.StudentRef;
import com.odel.support.dto.PeerDtos.UserView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Builds the Caller for a request (read before any transaction opens). */
@Service
public class Callers {
    private final PeerClient peers;

    public Callers(PeerClient peers) {
        this.peers = peers;
    }

    /** The signed-in person with their name, email, student record or coordinated centres. */
    public Caller of(CurrentUser user) {
        Role role = user.activeRole();
        if (role == null) {
            throw ApiException.forbidden();
        }
        if (role == Role.STUDENT) {
            StudentRef student = peers.studentByUser(user.userId());
            return new Caller(user.userId(), user.tenantId(), role, student.fullName(), student.email(), student, Set.of());
        }
        String name = "Staff member";
        String email = null;
        try {
            UserView found = peers.user(user.userId());
            if (found != null && found.fullName() != null) {
                name = found.fullName();
                email = found.email();
            }
        } catch (RuntimeException e) {
            // The name is only for display and the audit line.
        }
        Set<UUID> centres = coordinatedCentres(user, role);
        return new Caller(user.userId(), user.tenantId(), role, name, email, null, centres);
    }

    private Set<UUID> coordinatedCentres(CurrentUser user, Role role) {
        Set<UUID> centres = new LinkedHashSet<>();
        if (role != Role.CENTRE_COORDINATOR) {
            return centres;
        }
        for (CentreCoordinator centre : peers.coordinators()) {
            if (user.userId().equals(centre.userId())) {
                centres.add(centre.centreId());
            }
        }
        return centres;
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }
}
