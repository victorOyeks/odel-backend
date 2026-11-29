package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.StaffMember;
import com.odel.results.dto.PeerDtos.StaffRole;
import com.odel.results.entity.Sheet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who may do what. The lecturer: the courses Staffing gives her this session. HOD: courses of the departments of her HOD roles. DEAN
 * (the faculty board): her faculties. ODeL director: the director step, publishing, change sign-off. Senate is recorded by REGISTRY or
 * ODEL_ADMIN. MANAGEMENT reads.
 */
@Service
public class AccessService {
    public static final Set<Role> STAFF = EnumSet.of(Role.LECTURER, Role.HOD, Role.DEAN, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY, Role.MANAGEMENT);
    /** See every sheet of the university. */
    public static final Set<Role> SEE_ALL = EnumSet.of(Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY, Role.MANAGEMENT);
    private final PeerClient peers;

    public AccessService(PeerClient peers) {
        this.peers = peers;
    }

    public void requireStaff(CurrentUser cu) {
        if (cu.activeRole() == null || !STAFF.contains(cu.activeRole())) throw ApiException.forbidden();
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }

    /** The departments (HOD) or faculties (DEAN) of the caller's roles. */
    public Set<UUID> scopes(UUID userId, Role role) {
        Set<UUID> out = new HashSet<>();
        for (StaffMember m : peers.staff(role.name())) {
            if (!m.id().equals(userId) || m.roles() == null) continue;
            for (StaffRole r : m.roles()) if (role.name().equals(r.role()) && r.scopeId() != null) out.add(r.scopeId());
        }
        return out;
    }

    /** Can the caller see this sheet at all? */
    public boolean sees(CurrentUser cu, Sheet s) {
        Role r = cu.activeRole();
        if (r == null) return false;
        if (SEE_ALL.contains(r)) return true;
        if (r == Role.LECTURER) return cu.userId().equals(s.getLecturerId());
        if (r == Role.HOD) return s.getDepartmentId() != null && scopes(cu.userId(), Role.HOD).contains(s.getDepartmentId());
        if (r == Role.DEAN) return s.getFacultyId() != null && scopes(cu.userId(), Role.DEAN).contains(s.getFacultyId());
        return false;
    }

    public void requireSees(CurrentUser cu, Sheet s) {
        requireStaff(cu);
        if (!sees(cu, s)) {
            if (cu.activeRole() == Role.LECTURER) throw notYourCourse(s.getCourseCode());
            if (cu.activeRole() == Role.HOD) throw new ApiException(HttpStatus.FORBIDDEN, "not_your_department", s.getCourseCode() + " is not in your department.");
            if (cu.activeRole() == Role.DEAN) throw new ApiException(HttpStatus.FORBIDDEN, "not_your_faculty", s.getCourseCode() + " is not in your faculty.");
            throw ApiException.forbidden();
        }
    }

    public static ApiException notYourCourse(String code) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_course", "You do not lecture " + code + " this session. Ask the ODeL office to name you on Staffing.");
    }

    /** The course's lecturer, for typing scores, submitting and asking for changes. */
    public void requireLecturer(CurrentUser cu, Sheet s) {
        requireStaff(cu);
        if (cu.activeRole() == Role.LECTURER) {
            if (!cu.userId().equals(s.getLecturerId())) throw notYourCourse(s.getCourseCode());
            return;
        }
        if (sees(cu, s)) throw new ApiException(HttpStatus.FORBIDDEN, "lecturer_only", "The course lecturer enters and submits the scores. You can follow the sheet here.");
        throw ApiException.forbidden();
    }

    /** May the caller act (approve or return) at this step for this sheet? */
    public boolean actsAt(CurrentUser cu, String kind, Sheet s) {
        Role r = cu.activeRole();
        if (r == null) return false;
        return switch (kind) {
            case "HOD" -> r == Role.HOD && s.getDepartmentId() != null && scopes(cu.userId(), Role.HOD).contains(s.getDepartmentId());
            case "FACULTY_BOARD" -> r == Role.DEAN && s.getFacultyId() != null && scopes(cu.userId(), Role.DEAN).contains(s.getFacultyId());
            case "DIRECTOR" -> r == Role.ODEL_DIRECTOR;
            case "SENATE" -> r == Role.REGISTRY || r == Role.ODEL_ADMIN;
            default -> false;
        };
    }

    /** The step kind the caller's role acts at (null for none). */
    public static String stepOf(Role r) {
        if (r == null) return null;
        return switch (r) {
            case HOD -> "HOD";
            case DEAN -> "FACULTY_BOARD";
            case ODEL_DIRECTOR -> "DIRECTOR";
            case REGISTRY, ODEL_ADMIN -> "SENATE";
            default -> null;
        };
    }

    public static void requireAny(CurrentUser cu, Role... roles) {
        if (cu.activeRole() == null || Arrays.stream(roles).noneMatch(r -> r == cu.activeRole())) {
            if (cu.activeRole() != null && STAFF.contains(cu.activeRole())) throw readOnly();
            throw ApiException.forbidden();
        }
    }

    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, cu.activeRole() == null ? null : cu.activeRole().name());
    }

    /** Everyone who acts at a step for a sheet (for "waiting for you" messages). */
    public List<UUID> approvers(String kind, UUID departmentId, UUID facultyId) {
        List<UUID> out = new ArrayList<>();
        switch (kind) {
            case "HOD" -> out.addAll(holders(Role.HOD, departmentId));
            case "FACULTY_BOARD" -> out.addAll(holders(Role.DEAN, facultyId));
            case "DIRECTOR" -> out.addAll(holders(Role.ODEL_DIRECTOR, null));
            case "SENATE" -> {
                out.addAll(holders(Role.REGISTRY, null));
                if (out.isEmpty()) out.addAll(holders(Role.ODEL_ADMIN, null));
            }
            default -> { }
        }
        return out.stream().distinct().toList();
    }

    private List<UUID> holders(Role role, UUID scopeId) {
        List<UUID> out = new ArrayList<>();
        try {
            for (StaffMember m : peers.staff(role.name())) {
                if ("SUSPENDED".equals(m.status()) || m.roles() == null) continue;
                for (StaffRole r : m.roles()) {
                    if (role.name().equals(r.role()) && (scopeId == null || scopeId.equals(r.scopeId()))) { out.add(m.id()); break; }
                }
            }
        } catch (RuntimeException ignored) { }
        return out;
    }
}
