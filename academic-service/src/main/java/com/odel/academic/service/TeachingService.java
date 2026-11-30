package com.odel.academic.service;

import com.odel.academic.dto.TeachingDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Course;
import com.odel.academic.entity.StaffAssignment;
import com.odel.academic.repository.CourseRepository;
import com.odel.academic.repository.SessionRepository;
import com.odel.academic.repository.StaffAssignmentRepository;
import com.odel.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** The catalogue with each course's lecturer and facilitators in a session (content-service, B3). */
@Service
public class TeachingService {
    private final SessionRepository sessions;
    private final SessionService sessionService;
    private final CourseRepository courses;
    private final StaffAssignmentRepository staffing;

    public TeachingService(SessionRepository sessions, SessionService sessionService, CourseRepository courses, StaffAssignmentRepository staffing) {
        this.sessions = sessions;
        this.sessionService = sessionService;
        this.courses = courses;
        this.staffing = staffing;
    }

    /**
     * Every course with its teaching staff and exam officer in the session (default: the current one); with userId, only the courses that
     * person lectures or facilitates.
     */
    @Transactional(readOnly = true)
    public Teaching teaching(UUID sessionId, UUID userId) {
        AcademicSession session = sessionFor(sessionId);
        if (session == null) {
            return new Teaching(null, List.of());
        }
        Map<UUID, List<StaffAssignment>> staffByCourse = teachingStaffByCourse(session.getId());
        List<TaughtCourse> out = new ArrayList<>();
        for (Course course : courses.sorted()) {
            List<StaffAssignment> staff = staffByCourse.getOrDefault(course.getId(), List.of());
            TaughtCourse taught = taughtCourse(course, staff);
            // With userId, only what that person lectures or facilitates (content-service).
            if (userId != null && !userId.equals(taught.lecturerId()) && !taught.facilitatorIds().contains(userId)) {
                continue;
            }
            out.add(taught);
        }
        return new Teaching(new SessionRef(session.getId(), session.getName()), out);
    }

    private AcademicSession sessionFor(UUID sessionId) {
        if (sessionId != null) {
            return sessions.findById(sessionId).orElseThrow(ApiException::notFound);
        }
        return sessionService.current().orElse(null);
    }

    /** Lecturers, facilitators and exam officers of the session, grouped by course (one query). */
    private Map<UUID, List<StaffAssignment>> teachingStaffByCourse(UUID sessionId) {
        Map<UUID, List<StaffAssignment>> byCourse = new HashMap<>();
        for (StaffAssignment assignment : staffing.findBySessionId(sessionId)) {
            if (assignment.getCourseId() == null || assignment.getKind() == StaffAssignment.Kind.COORDINATOR) {
                continue;
            }
            byCourse.computeIfAbsent(assignment.getCourseId(), key -> new ArrayList<>()).add(assignment);
        }
        return byCourse;
    }

    /** One course with its lecturer, facilitators (each with the centre they look after) and exam officer. */
    static TaughtCourse taughtCourse(Course course, List<StaffAssignment> staff) {
        UUID lecturerId = null;
        UUID examOfficerId = null;
        List<UUID> facilitatorIds = new ArrayList<>();
        List<Facilitator> facilitators = new ArrayList<>();
        for (StaffAssignment assignment : staff) {
            if (assignment.getKind() == StaffAssignment.Kind.LECTURER && lecturerId == null) {
                lecturerId = assignment.getUserId();
            }
            if (assignment.getKind() == StaffAssignment.Kind.EXAM_OFFICER && examOfficerId == null) {
                examOfficerId = assignment.getUserId();
            }
            if (assignment.getKind() == StaffAssignment.Kind.FACILITATOR) {
                if (!facilitatorIds.contains(assignment.getUserId())) {
                    facilitatorIds.add(assignment.getUserId());
                }
                facilitators.add(new Facilitator(assignment.getUserId(), assignment.getCentreId()));
            }
        }
        CourseRef ref = new CourseRef(course.getId(), course.getCode(), course.getTitle(), course.getUnits(), course.getLevel(), course.getSemester());
        return new TaughtCourse(ref, lecturerId, facilitatorIds, examOfficerId, facilitators);
    }
}
