package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.PeerDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who may do what on a course. Staffing is the single source of truth: the course's exam officer (and the ODeL admin) manage its bank and
 * exam; the course's lecturer adds questions, marks theory and uploads paper scores; the director and management read.
 */
@Service
public class AccessService {
    /** MANAGE: exam officer of the course or ODeL admin. LECTURE: the course's lecturer. READ: director, management. */
    public enum Level { MANAGE, LECTURE, READ }

    static final Set<Role> STAFF = EnumSet.of(Role.ODEL_ADMIN, Role.EXAM_OFFICER, Role.LECTURER, Role.ODEL_DIRECTOR, Role.MANAGEMENT);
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

    public Level level(CurrentUser cu, TaughtCourse t) {
        requireStaff(cu);
        Role r = cu.activeRole();
        if (r == Role.ODEL_ADMIN) return Level.MANAGE;
        if (r == Role.ODEL_DIRECTOR || r == Role.MANAGEMENT) return Level.READ;
        if (r == Role.EXAM_OFFICER && cu.userId().equals(t.examOfficerId())) return Level.MANAGE;
        if (r == Role.LECTURER && cu.userId().equals(t.lecturerId())) return Level.LECTURE;
        throw notYours(t);
    }

    public static ApiException notYours(TaughtCourse t) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_course", "You are not the exam officer or lecturer for " + t.course().code()
                + " this session. Ask the ODeL office to name you on Staffing.");
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }

    /** Is this course in the caller's lists? (exam officer: theirs; lecturer: hers; admin, director, management: all) */
    public boolean sees(CurrentUser cu, TaughtCourse t) {
        Role r = cu.activeRole();
        if (r == Role.EXAM_OFFICER) return cu.userId().equals(t.examOfficerId());
        if (r == Role.LECTURER) return cu.userId().equals(t.lecturerId());
        return isStaff(cu);
    }

    public Level manage(CurrentUser cu, TaughtCourse t) {
        Level l = level(cu, t);
        if (l != Level.MANAGE) throw readOnly();
        return l;
    }

    /** Adding and editing questions, marking, scores: the lecturer or a manager. */
    public Level contribute(CurrentUser cu, TaughtCourse t) {
        Level l = level(cu, t);
        if (l == Level.READ) throw readOnly();
        return l;
    }

    /** Theory marking and paper scores: the course lecturer or the ODeL admin. */
    public void mark(CurrentUser cu, TaughtCourse t) {
        Level l = level(cu, t);
        if (l == Level.LECTURE || cu.activeRole() == Role.ODEL_ADMIN) return;
        throw new ApiException(HttpStatus.FORBIDDEN, "lecturer_marks", "The course lecturer marks this. You can follow it on Marking progress.");
    }

    public String actorName(UUID userId) {
        return peers.name(userId);
    }

    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, cu.activeRole() == null ? null : cu.activeRole().name());
    }
}
