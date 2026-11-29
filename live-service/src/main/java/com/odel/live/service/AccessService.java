package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.live.client.PeerClient;
import com.odel.live.dto.PeerDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who may do what. The course's lecturer and the ODeL admin manage its classes; facilitators of the course, the director and
 * management read; coordinators read, with attendance limited to their centres. Students: only courses they are registered for.
 */
@Service
public class AccessService {
    public enum Level { EDIT, READ }

    static final Set<Role> STAFF = EnumSet.of(Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.MANAGEMENT, Role.CENTRE_COORDINATOR, Role.LECTURER, Role.FACILITATOR);
    private final PeerClient peers;

    public AccessService(PeerClient peers) {
        this.peers = peers;
    }

    public static boolean isStaff(CurrentUser cu) {
        return cu.activeRole() != null && STAFF.contains(cu.activeRole());
    }

    public void requireStaff(CurrentUser cu) {
        if (!isStaff(cu)) throw ApiException.forbidden();
    }

    /** Edit or read on a course; 403 when the staff member has nothing to do with it. */
    public Level level(CurrentUser cu, TaughtCourse t) {
        requireStaff(cu);
        Role r = cu.activeRole();
        if (r == Role.ODEL_ADMIN) return Level.EDIT;
        if (r == Role.ODEL_DIRECTOR || r == Role.MANAGEMENT || r == Role.CENTRE_COORDINATOR) return Level.READ;
        if (cu.userId().equals(t.lecturerId())) return r == Role.LECTURER ? Level.EDIT : Level.READ;
        if (t.facilitatorIds() != null && t.facilitatorIds().contains(cu.userId())) return Level.READ;
        throw new ApiException(HttpStatus.FORBIDDEN, "not_your_course", "You do not teach " + t.course().code() + " this session. Ask the ODeL office if that is wrong.");
    }

    public boolean canEdit(CurrentUser cu, TaughtCourse t) {
        try {
            return level(cu, t) == Level.EDIT;
        } catch (ApiException e) {
            return false;
        }
    }

    public void edit(CurrentUser cu, TaughtCourse t) {
        if (level(cu, t) != Level.EDIT) throw new ApiException(HttpStatus.FORBIDDEN, "read_only",
                "You can view this class but not change it. Ask the course lecturer or the ODeL office.");
    }

    /** Courses a staff member sees in lists: lecturers and facilitators their own, everyone else all. */
    public boolean sees(CurrentUser cu, TaughtCourse t) {
        Role r = cu.activeRole();
        if (r == Role.LECTURER || r == Role.FACILITATOR) {
            return cu.userId().equals(t.lecturerId()) || (t.facilitatorIds() != null && t.facilitatorIds().contains(cu.userId()));
        }
        return isStaff(cu);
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

    /** The courses the student is registered for in a semester. */
    public Set<UUID> registered(StudentRef s, UUID semesterId) {
        StudentCourses sc = peers.registered(s.id(), semesterId);
        Set<UUID> out = new LinkedHashSet<>();
        if (sc != null && sc.registered() && sc.courses() != null) for (RegCourse c : sc.courses()) out.add(c.courseId());
        return out;
    }

    /** A coordinator's centres in the session; empty Optional = no limit. */
    public Optional<Set<UUID>> centreLimit(CurrentUser cu, UUID sessionId) {
        if (cu.activeRole() != Role.CENTRE_COORDINATOR) return Optional.empty();
        Coordinators c = peers.coordinators(sessionId);
        Set<UUID> mine = new HashSet<>();
        if (c != null && c.items() != null) for (CentreCoordinator x : c.items()) if (cu.userId().equals(x.userId())) mine.add(x.centreId());
        return Optional.of(mine);
    }

    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, cu.activeRole() == null ? null : cu.activeRole().name());
    }
}
