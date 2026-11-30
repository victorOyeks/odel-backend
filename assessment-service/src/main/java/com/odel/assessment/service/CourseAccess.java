package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.PeerDtos.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who may do what on a course, from academic Staffing (the one source of truth). The lecturer sets and marks; a facilitator marks the
 * students of his centres; the HOD reads her department's courses; the ODeL director, ODeL admin and management read every course.
 * Students are handled in StudentAccess.
 */
@Service
public class CourseAccess {
    public enum Seat { LECTURER, FACILITATOR, VIEWER }

    /** The caller's place on one course this session. centreIds: the centres a facilitator marks. */
    public record CourseSeat(
            UUID courseId,
            String code,
            String title,
            Seat seat,
            Set<UUID> centreIds,
            UUID lecturerId,
            List<CentreFacilitator> facilitators
    ) {
        public boolean isLecturer() {
            return seat == Seat.LECTURER;
        }

        /** May the caller see the work of a student of this centre? (A facilitator: his centres only.) */
        public boolean marksOrViews(UUID centreId) {
            if (seat == Seat.FACILITATOR) {
                return centreIds.contains(centreId);
            }
            return true;
        }

        /** May the caller mark a student of this centre? */
        public boolean marks(UUID centreId) {
            if (seat == Seat.LECTURER) {
                return true;
            }
            return seat == Seat.FACILITATOR && centreIds.contains(centreId);
        }
    }

    /** The semester new work belongs to: the current one. */
    public record Term(UUID semesterId, UUID sessionId, String sessionName, String label) {}

    private static final Set<Role> SEE_ALL = EnumSet.of(Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.MANAGEMENT);
    private final PeerClient peers;

    public CourseAccess(PeerClient peers) {
        this.peers = peers;
    }

    /** The current semester, or 409 when the university has none running. */
    public Term currentTerm() {
        Semesters semesters = peers.semesters();
        if (semesters == null || semesters.currentSemesterId() == null || semesters.items() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "no_semester", "No semester is running yet. Ask the ODeL office to set up the session.");
        }
        for (SemesterItem semester : semesters.items()) {
            if (semester.id().equals(semesters.currentSemesterId())) {
                return new Term(semester.id(), semester.sessionId(), semester.sessionName(), semester.label());
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "no_semester", "No semester is running yet. Ask the ODeL office to set up the session.");
    }

    /** The label of any semester of the university ("2026/2027 · 1st semester"). */
    public String semesterLabel(UUID semesterId) {
        Semesters semesters = peers.semesters();
        if (semesters == null || semesters.items() == null) {
            return null;
        }
        for (SemesterItem semester : semesters.items()) {
            if (semester.id().equals(semesterId)) {
                return semester.label();
            }
        }
        return null;
    }

    /** The caller's seat on a course; 404 for a course this university does not run, 403 when the course is not hers. */
    public CourseSeat seat(CurrentUser cu, UUID courseId) {
        Term term = currentTerm();
        TaughtCourse course = taughtCourse(term.sessionId(), courseId);
        if (course == null) {
            throw ApiException.notFound();
        }
        CourseSeat seat = seatOn(cu, course, term.sessionId());
        if (seat == null) {
            throw refusal(cu, course.course().code());
        }
        return seat;
    }

    /** The course's lecturer this session (null when Staffing names none). */
    public UUID lecturerOf(UUID courseId) {
        Term term = currentTerm();
        TaughtCourse course = taughtCourse(term.sessionId(), courseId);
        if (course == null) {
            return null;
        }
        return course.lecturerId();
    }

    /** Every course the caller teaches, heads or oversees this session. */
    public List<CourseSeat> myCourses(CurrentUser cu) {
        Term term = currentTerm();
        Teaching teaching = peers.teaching(term.sessionId());
        List<CourseSeat> out = new ArrayList<>();
        if (teaching == null || teaching.items() == null) {
            return out;
        }
        for (TaughtCourse course : teaching.items()) {
            CourseSeat seat = seatOn(cu, course, term.sessionId());
            if (seat != null) {
                out.add(seat);
            }
        }
        return out;
    }

    private TaughtCourse taughtCourse(UUID sessionId, UUID courseId) {
        Teaching teaching = peers.teaching(sessionId);
        if (teaching == null || teaching.items() == null) {
            return null;
        }
        for (TaughtCourse course : teaching.items()) {
            if (course.course().id().equals(courseId)) {
                return course;
            }
        }
        return null;
    }

    private CourseSeat seatOn(CurrentUser cu, TaughtCourse course, UUID sessionId) {
        Role role = cu.activeRole();
        if (role == null) {
            return null;
        }
        if (role == Role.LECTURER && cu.userId().equals(course.lecturerId())) {
            return newSeat(course, Seat.LECTURER, Set.of());
        }
        if (role == Role.FACILITATOR) {
            Set<UUID> centres = facilitatedCentres(cu.userId(), course);
            if (centres.isEmpty()) {
                return null;
            }
            return newSeat(course, Seat.FACILITATOR, centres);
        }
        if (role == Role.HOD && headsDepartmentOf(cu.userId(), course.course().id(), sessionId)) {
            return newSeat(course, Seat.VIEWER, Set.of());
        }
        if (SEE_ALL.contains(role)) {
            return newSeat(course, Seat.VIEWER, Set.of());
        }
        return null;
    }

    private static CourseSeat newSeat(TaughtCourse course, Seat seat, Set<UUID> centres) {
        List<CentreFacilitator> facilitators = course.facilitators();
        if (facilitators == null) {
            facilitators = List.of();
        }
        return new CourseSeat(
                course.course().id(),
                course.course().code(),
                course.course().title(),
                seat,
                centres,
                course.lecturerId(),
                facilitators
        );
    }

    private static Set<UUID> facilitatedCentres(UUID userId, TaughtCourse course) {
        Set<UUID> centres = new HashSet<>();
        if (course.facilitators() == null) {
            return centres;
        }
        for (CentreFacilitator facilitator : course.facilitators()) {
            if (userId.equals(facilitator.userId()) && facilitator.centreId() != null) {
                centres.add(facilitator.centreId());
            }
        }
        return centres;
    }

    private boolean headsDepartmentOf(UUID userId, UUID courseId, UUID sessionId) {
        UUID departmentId = departmentOf(courseId, sessionId);
        if (departmentId == null) {
            return false;
        }
        return departmentsHeadedBy(userId).contains(departmentId);
    }

    private UUID departmentOf(UUID courseId, UUID sessionId) {
        Grading grading = peers.grading(sessionId);
        if (grading == null || grading.courses() == null) {
            return null;
        }
        for (CourseHome home : grading.courses()) {
            if (home.id().equals(courseId)) {
                return home.departmentId();
            }
        }
        return null;
    }

    private Set<UUID> departmentsHeadedBy(UUID userId) {
        Set<UUID> departments = new HashSet<>();
        for (StaffMember member : peers.staff(Role.HOD.name())) {
            if (!member.id().equals(userId) || member.roles() == null) {
                continue;
            }
            for (StaffRole staffRole : member.roles()) {
                if (Role.HOD.name().equals(staffRole.role()) && staffRole.scopeId() != null) {
                    departments.add(staffRole.scopeId());
                }
            }
        }
        return departments;
    }

    private static ApiException refusal(CurrentUser cu, String code) {
        if (cu.activeRole() == Role.HOD) {
            return new ApiException(HttpStatus.FORBIDDEN, "not_your_department", code + " is not in your department.");
        }
        if (cu.activeRole() == Role.LECTURER || cu.activeRole() == Role.FACILITATOR) {
            return new ApiException(HttpStatus.FORBIDDEN, "not_your_course",
                    "You do not teach " + code + " this session. Ask the ODeL office to name you on Staffing.");
        }
        return ApiException.forbidden();
    }

    /** Only the course's lecturer sets work, releases marks, decides extensions and sends coursework. */
    public static void requireLecturer(CourseSeat seat) {
        if (seat.isLecturer()) {
            return;
        }
        if (seat.seat() == Seat.FACILITATOR) {
            throw new ApiException(HttpStatus.FORBIDDEN, "lecturer_only",
                    "Only the lecturer of " + seat.code() + " can do this. You can mark your group's work.");
        }
        throw readOnly();
    }

    /** The lecturer, or the facilitator of the student's centre. */
    public static void requireMarker(CourseSeat seat, UUID centreId, String studentName, String centreName) {
        if (seat.marks(centreId)) {
            return;
        }
        if (seat.seat() == Seat.FACILITATOR) {
            String group = centreName == null ? "another" : "the " + centreName;
            throw new ApiException(HttpStatus.FORBIDDEN, "not_your_group",
                    studentName + " is in " + group + " group. Only its facilitator or the lecturer marks it.");
        }
        throw readOnly();
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }

    /** Who the audit log names. */
    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        if (name == null) {
            name = "Unknown";
        }
        String role = null;
        if (cu.activeRole() != null) {
            role = cu.activeRole().name();
        }
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name, role);
    }

    /** The CA total of a course: the CA weight of its first programme's rules, else the university's default (30). */
    public int caTotal(UUID courseId, UUID sessionId) {
        Grading grading = peers.grading(sessionId);
        if (grading == null) {
            return 30;
        }
        UUID programmeId = firstProgrammeOf(grading, courseId);
        if (programmeId != null && grading.programmes() != null) {
            for (ProgrammeRules programme : grading.programmes()) {
                if (programme.id().equals(programmeId) && programme.rules() != null) {
                    return programme.rules().caWeight();
                }
            }
        }
        if (grading.defaultRules() == null) {
            return 30;
        }
        return grading.defaultRules().caWeight();
    }

    private static UUID firstProgrammeOf(Grading grading, UUID courseId) {
        if (grading.courses() == null) {
            return null;
        }
        for (CourseHome home : grading.courses()) {
            if (home.id().equals(courseId) && home.programmeIds() != null && !home.programmeIds().isEmpty()) {
                return home.programmeIds().get(0);
            }
        }
        return null;
    }
}
