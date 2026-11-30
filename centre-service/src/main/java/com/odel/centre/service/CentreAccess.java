package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who may do what (docs/api-b7-centres.md "Who may call"). A centre coordinator: exactly the centres she coordinates this session
 * (academic staffing, the one source of truth). The ODeL admin: every centre, and approves profile changes. The ODeL director: every
 * centre read-only, and may message. University management: read-only everywhere (403 read_only on any write).
 */
@Service
public class CentreAccess {
    public enum What { READ, WRITE, MESSAGE }

    public static final Set<Role> STAFF = EnumSet.of(Role.CENTRE_COORDINATOR, Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.MANAGEMENT);
    static final Set<Role> ALL_CENTRES = EnumSet.of(Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.MANAGEMENT);

    private final PeerClient peers;

    public CentreAccess(PeerClient peers) {
        this.peers = peers;
    }

    public void staff(CurrentUser cu) {
        if (cu.activeRole() == null || !STAFF.contains(cu.activeRole())) throw ApiException.forbidden();
    }

    /** The centres this person works with; empty Optional = every centre. */
    public Optional<Set<UUID>> centres(CurrentUser cu) {
        staff(cu);
        if (ALL_CENTRES.contains(cu.activeRole())) return Optional.empty();
        Set<UUID> mine = new LinkedHashSet<>();
        for (CentreCoordinator c : peers.coordinators()) if (cu.userId().equals(c.userId())) mine.add(c.centreId());
        return Optional.of(mine);
    }

    /** The centre (of this university: else 404), if the caller may do {@code what} there. */
    public CentreRef centre(CurrentUser cu, UUID centreId, What what) {
        CentreRef c = find(centreId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre."));
        Optional<Set<UUID>> mine = centres(cu);
        if (mine.isPresent() && !mine.get().contains(centreId)) throw notYourCentre(c.name());
        write(cu, what);
        return c;
    }

    /** A write the caller's role may make at all (centre aside): coordinators and the ODeL admin change; the director only messages. */
    public void write(CurrentUser cu, What what) {
        Role r = cu.activeRole();
        boolean ok = switch (what) {
            case READ -> true;
            case WRITE -> r == Role.CENTRE_COORDINATOR || r == Role.ODEL_ADMIN;
            case MESSAGE -> r == Role.CENTRE_COORDINATOR || r == Role.ODEL_ADMIN || r == Role.ODEL_DIRECTOR;
        };
        if (!ok) throw readOnly();
    }

    public Optional<CentreRef> find(UUID centreId) {
        Reference ref = peers.reference();
        if (ref == null || ref.centres() == null) return Optional.empty();
        return ref.centres().stream().filter(c -> c.id().equals(centreId)).findFirst();
    }

    public void requireAdmin(CurrentUser cu) {
        staff(cu);
        if (cu.activeRole() != Role.ODEL_ADMIN) throw cu.activeRole() == Role.CENTRE_COORDINATOR ? ApiException.forbidden() : readOnly();
    }

    public static ApiException notYourCentre(String centreName) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_centre", "This is " + centreName + ". You can only see the centres you coordinate.");
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }

    public StudentRef student(CurrentUser cu) {
        if (cu.activeRole() != Role.STUDENT) throw ApiException.forbidden();
        try {
            return peers.studentByUser(cu.userId());
        } catch (ApiException e) {
            if (e.status() == HttpStatus.NOT_FOUND) throw new ApiException(HttpStatus.FORBIDDEN, "no_student_record",
                    "We could not find your student record. Contact your study centre.");
            throw e;
        }
    }

    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, cu.activeRole() == null ? null : cu.activeRole().name());
    }
}
