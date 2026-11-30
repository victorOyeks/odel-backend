package com.odel.academic.service;

import com.odel.academic.dto.TeachingDtos.TaughtCourse;
import com.odel.academic.entity.Course;
import com.odel.academic.entity.StaffAssignment;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingCourseTest {

    @Test
    void eachFacilitatorKeepsTheCentreTheyLookAfter() {
        Course course = new Course();
        course.setId(UUID.randomUUID());
        course.setCode("CSC 201");
        course.setTitle("Data Structures");
        UUID lecturer = UUID.randomUUID();
        UUID ojo = UUID.randomUUID();
        UUID akure = UUID.randomUUID();
        UUID ondo = UUID.randomUUID();

        TaughtCourse taught = TeachingService.taughtCourse(course, List.of(
                assignment(StaffAssignment.Kind.LECTURER, lecturer, null),
                assignment(StaffAssignment.Kind.FACILITATOR, ojo, akure),
                assignment(StaffAssignment.Kind.FACILITATOR, ojo, ondo)));

        assertThat(taught.lecturerId()).isEqualTo(lecturer);
        assertThat(taught.facilitatorIds()).containsExactly(ojo);
        assertThat(taught.facilitators()).hasSize(2);
        assertThat(taught.facilitators().get(0).centreId()).isEqualTo(akure);
        assertThat(taught.facilitators().get(1).centreId()).isEqualTo(ondo);
        assertThat(taught.examOfficerId()).isNull();
    }

    private static StaffAssignment assignment(StaffAssignment.Kind kind, UUID userId, UUID centreId) {
        StaffAssignment assignment = new StaffAssignment();
        assignment.setKind(kind);
        assignment.setUserId(userId);
        assignment.setCentreId(centreId);
        return assignment;
    }
}
