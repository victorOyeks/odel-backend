package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who may do what (docs/api-b5-cbt.md "Who may call"). The exam officer and the ODeL admin run the timetable for the whole university;
 * a centre coordinator her centres (academic staffing); an invigilator the centres of her INVIGILATOR roles; the director and
 * management read. Students only their own timetable and slip.
 */
@Service
public class Access {
    public enum What { READ, SEATS, CONSOLE }

    static final Set<Role> STAFF = EnumSet.of(Role.ODEL_ADMIN, Role.EXAM_OFFICER, Role.ODEL_DIRECTOR, Role.MANAGEMENT, Role.CENTRE_COORDINATOR,
            Role.INVIGILATOR);
    static final Set<Role> TIMETABLE = EnumSet.of(Role.ODEL_ADMIN, Role.EXAM_OFFICER);
    static final Set<Role> ALL_CENTRES = EnumSet.of(Role.ODEL_ADMIN, Role.EXAM_OFFICER, Role.ODEL_DIRECTOR, Role.MANAGEMENT);

    private final PeerClient peers;

    public Access(PeerClient peers) {
        this.peers = peers;
    }

    public void staff(CurrentUser cu) {
        if (cu.activeRole() == null || !STAFF.contains(cu.activeRole())) throw ApiException.forbidden();
    }

    /** Timetable changes: the exam officer and the ODeL admin. */
    public void timetable(CurrentUser cu) {
        staff(cu);
        if (!TIMETABLE.contains(cu.activeRole())) throw readOnly();
    }

    public boolean canTimetable(CurrentUser cu) {
        return cu.activeRole() != null && TIMETABLE.contains(cu.activeRole());
    }

    /** The centres this person works with; empty Optional = every centre. */
    public Optional<Set<UUID>> centres(CurrentUser cu) {
        staff(cu);
        Role r = cu.activeRole();
        if (ALL_CENTRES.contains(r)) return Optional.empty();
        Set<UUID> mine = new LinkedHashSet<>();
        if (r == Role.CENTRE_COORDINATOR) {
            Coordinators c = peers.coordinators(null);
            if (c != null && c.items() != null) for (CentreCoordinator x : c.items()) if (cu.userId().equals(x.userId())) mine.add(x.centreId());
        } else if (r == Role.INVIGILATOR) {
            for (Staff s : peers.staff("INVIGILATOR")) {
                if (!cu.userId().equals(s.id()) || s.roles() == null) continue;
                for (StaffRole sr : s.roles()) if ("INVIGILATOR".equals(sr.role()) && sr.scopeId() != null) mine.add(sr.scopeId());
            }
        }
        return Optional.of(mine);
    }

    /**
     * A centre's things: READ for anyone who works there (and the all-centre roles), SEATS for its coordinator and the ODeL admin,
     * CONSOLE for its coordinator, its invigilators and the ODeL admin.
     */
    public void centre(CurrentUser cu, UUID centreId, String centreName, What what) {
        Optional<Set<UUID>> mine = centres(cu);
        Role r = cu.activeRole();
        if (mine.isPresent() && !mine.get().contains(centreId)) throw new ApiException(HttpStatus.FORBIDDEN, "not_your_centre",
                "This sitting is at " + centreName + ". You can only run sittings at your own centre.");
        if (what == What.READ) return;
        boolean ok = switch (what) {
            case SEATS -> r == Role.ODEL_ADMIN || r == Role.CENTRE_COORDINATOR;
            case CONSOLE -> r == Role.ODEL_ADMIN || r == Role.CENTRE_COORDINATOR || r == Role.INVIGILATOR;
            default -> true;
        };
        if (!ok) throw readOnly();
    }

    public boolean can(CurrentUser cu, UUID centreId, What what) {
        try {
            centre(cu, centreId, "", what);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it. Ask the exams unit or the centre coordinator.");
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
