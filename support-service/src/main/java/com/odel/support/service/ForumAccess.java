package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.Role;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.RegCourse;
import com.odel.support.dto.PeerDtos.StudentCourses;
import com.odel.support.dto.PeerDtos.TaughtCourse;
import com.odel.support.dto.PeerDtos.Teaching;
import com.odel.support.entity.Forum;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Who is who in a course forum. Members: students registered for the course that semester. Moderators: the course's lecturer and
 * facilitators this session, and the ODeL admin. Readers: the director and management. Everyone else is refused.
 */
@Service
public class ForumAccess {
    public enum ForumRole { MEMBER, MODERATOR, READER }

    private final PeerClient peers;
    private final SemesterLookup semesters;

    public ForumAccess(PeerClient peers, SemesterLookup semesters) {
        this.peers = peers;
        this.semesters = semesters;
    }

    /** The caller's place in this forum, or 403. */
    public ForumRole roleIn(Caller caller, Forum forum) {
        Role role = caller.role();
        if (role == Role.ODEL_ADMIN) {
            return ForumRole.MODERATOR;
        }
        if (caller.readsOnly()) {
            return ForumRole.READER;
        }
        if (role == Role.STUDENT) {
            if (registeredFor(caller, forum.getCourseId(), forum.getSemesterId())) {
                return ForumRole.MEMBER;
            }
            throw notInCourse(forum.getCourseCode());
        }
        if (role == Role.LECTURER || role == Role.FACILITATOR) {
            UUID sessionId = semesters.byId(forum.getSemesterId()).sessionId();
            TaughtCourse taught = taught(sessionId, forum.getCourseId());
            if (teaches(caller.userId(), taught)) {
                return ForumRole.MODERATOR;
            }
            throw new ApiException(HttpStatus.FORBIDDEN, "not_in_course", "You do not teach " + forum.getCourseCode() + " this session.");
        }
        throw ApiException.forbidden();
    }

    public boolean registeredFor(Caller caller, UUID courseId, UUID semesterId) {
        StudentCourses registration = peers.studentCourses(caller.student().id(), semesterId);
        if (registration == null || registration.courses() == null) {
            return false;
        }
        for (RegCourse course : registration.courses()) {
            if (courseId.equals(course.courseId())) {
                return true;
            }
        }
        return false;
    }

    /** The course as staffed in that session, or null. */
    public TaughtCourse taught(UUID sessionId, UUID courseId) {
        Teaching teaching = peers.teaching(sessionId);
        if (teaching == null || teaching.items() == null) {
            return null;
        }
        for (TaughtCourse course : teaching.items()) {
            if (course.course() != null && courseId.equals(course.course().id())) {
                return course;
            }
        }
        return null;
    }

    static boolean teaches(UUID userId, TaughtCourse taught) {
        if (taught == null) {
            return false;
        }
        if (userId.equals(taught.lecturerId())) {
            return true;
        }
        return taught.facilitatorIds() != null && taught.facilitatorIds().contains(userId);
    }

    /** The lecturer and facilitators of a course (the people told about a reported post). */
    public List<UUID> moderatorsOf(Forum forum) {
        UUID sessionId = semesters.byId(forum.getSemesterId()).sessionId();
        TaughtCourse taught = taught(sessionId, forum.getCourseId());
        List<UUID> ids = new ArrayList<>();
        if (taught == null) {
            return ids;
        }
        if (taught.lecturerId() != null) {
            ids.add(taught.lecturerId());
        }
        if (taught.facilitatorIds() != null) {
            for (UUID facilitator : taught.facilitatorIds()) {
                if (!ids.contains(facilitator)) {
                    ids.add(facilitator);
                }
            }
        }
        return ids;
    }

    /** How the author is shown on a post. */
    public static String authorRole(Caller caller) {
        Role role = caller.role();
        if (role == Role.ODEL_ADMIN) {
            return "ODeL office";
        }
        return role.label();
    }

    static ApiException notInCourse(String courseCode) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_in_course",
                "The " + courseCode + " forum is for students registered for " + courseCode + " this semester.");
    }

    public static ApiException readOnly() {
        return Callers.readOnly();
    }
}
