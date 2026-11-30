package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.Role;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.*;
import com.odel.support.entity.Forum;
import com.odel.support.service.ForumAccess.ForumRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Forum access only for students of that course, its lecturer and facilitators, and the ODeL office. */
class ForumAccessTest {
    final UUID csc201 = UUID.randomUUID();
    final UUID semester = UUID.randomUUID();
    final UUID session = UUID.randomUUID();
    final UUID bello = UUID.randomUUID();
    final UUID ojo = UUID.randomUUID();
    final Forum forum = new Forum();
    PeerClient peers;
    ForumAccess access;

    @BeforeEach
    void setUp() {
        forum.setCourseId(csc201);
        forum.setSemesterId(semester);
        forum.setCourseCode("CSC 201");
        peers = mock(PeerClient.class);
        SemesterLookup semesters = mock(SemesterLookup.class);
        when(semesters.byId(semester)).thenReturn(new SemesterItem(semester, session, "2026/2027", 1, null, LocalDate.now(), LocalDate.now()));
        CourseRef course = new CourseRef(csc201, "CSC 201", "Data Structures", 3, 200, 1);
        when(peers.teaching(session)).thenReturn(new Teaching(null, List.of(new TaughtCourse(course, bello, List.of(ojo), List.of()))));
        access = new ForumAccess(peers, semesters);
    }

    Caller student(boolean registered) {
        StudentRef record = new StudentRef(UUID.randomUUID(), UUID.randomUUID(), "WU/ODL/24/0153", "Adeola Okafor", "Adeola", null, null, null);
        List<RegCourse> courses = List.of();
        if (registered) {
            courses = List.of(new RegCourse(csc201, "CSC 201", "Data Structures"));
        }
        when(peers.studentCourses(record.id(), semester)).thenReturn(new StudentCourses(true, semester, courses));
        return new Caller(record.userId(), UUID.randomUUID(), Role.STUDENT, "Adeola Okafor", null, record, Set.of());
    }

    Caller staff(Role role, UUID userId) {
        return new Caller(userId, UUID.randomUUID(), role, "Staff", null, null, Set.of());
    }

    @Test
    void aStudentOfTheCourseIsAMemberAndAnyOtherStudentIsRefused() {
        assertThat(access.roleIn(student(true), forum)).isEqualTo(ForumRole.MEMBER);
        assertThatThrownBy(() -> access.roleIn(student(false), forum))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("registered for CSC 201")
                .extracting(e -> ((ApiException) e).code()).isEqualTo("not_in_course");
    }

    @Test
    void theLecturerAndFacilitatorModerateOtherStaffAreRefused() {
        assertThat(access.roleIn(staff(Role.LECTURER, bello), forum)).isEqualTo(ForumRole.MODERATOR);
        assertThat(access.roleIn(staff(Role.FACILITATOR, ojo), forum)).isEqualTo(ForumRole.MODERATOR);
        assertThatThrownBy(() -> access.roleIn(staff(Role.LECTURER, UUID.randomUUID()), forum))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("not_in_course");
        assertThatThrownBy(() -> access.roleIn(staff(Role.HOD, bello), forum))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("forbidden");
    }

    @Test
    void theOfficeModeratesAndManagementReads() {
        assertThat(access.roleIn(staff(Role.ODEL_ADMIN, UUID.randomUUID()), forum)).isEqualTo(ForumRole.MODERATOR);
        assertThat(access.roleIn(staff(Role.ODEL_DIRECTOR, UUID.randomUUID()), forum)).isEqualTo(ForumRole.READER);
        assertThat(access.roleIn(staff(Role.MANAGEMENT, UUID.randomUUID()), forum)).isEqualTo(ForumRole.READER);
        assertThat(access.moderatorsOf(forum)).containsExactly(bello, ojo);
    }
}
