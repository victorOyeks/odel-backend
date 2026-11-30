package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.PeerDtos.RegCourse;
import com.odel.assessment.dto.PeerDtos.StudentCourses;
import com.odel.assessment.dto.PeerDtos.StudentRef;
import com.odel.assessment.entity.Assessment;
import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A student reaches only her own work, in the courses she is registered for in the assessment's semester. */
@Service
public class StudentAccess {
    private final PeerClient peers;

    public StudentAccess(PeerClient peers) {
        this.peers = peers;
    }

    /** The signed-in student's record; staff get 403. */
    public StudentRef student(CurrentUser cu) {
        if (cu.activeRole() != Role.STUDENT) {
            throw ApiException.forbidden();
        }
        StudentRef student = peers.studentByUser(cu.userId());
        if (student == null) {
            throw ApiException.forbidden();
        }
        return student;
    }

    /** The courses she is registered for in a semester (none when she has not registered). */
    public List<UUID> registeredCourses(StudentRef student, UUID semesterId) {
        List<UUID> out = new ArrayList<>();
        StudentCourses courses = peers.studentCourses(student.id(), semesterId);
        if (courses == null || !courses.registered() || courses.courses() == null) {
            return out;
        }
        for (RegCourse course : courses.courses()) {
            out.add(course.courseId());
        }
        return out;
    }

    /** 403 not_registered unless she is registered for the assessment's course in its semester. A draft is not hers to see. */
    public void requireRegistered(StudentRef student, Assessment assessment) {
        if (assessment.isDraft()) {
            throw ApiException.notFound();
        }
        if (!registeredCourses(student, assessment.getSemesterId()).contains(assessment.getCourseId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "not_registered",
                    "You are not registered for " + assessment.getCourseCode() + " this semester.");
        }
    }
}
