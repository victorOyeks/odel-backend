package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.PeerDtos.*;
import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.security.SessionData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Role scope from Staffing: the lecturer sets and marks, the facilitator marks his centre only, the HOD and management read, another
 * lecturer is refused, and a course of another university (not in this university's catalogue) is not found.
 */
class CourseAccessTest {
    final UUID session = UUID.randomUUID(), semester = UUID.randomUUID(), csc201 = UUID.randomUUID(), department = UUID.randomUUID();
    final UUID bello = UUID.randomUUID(), ojo = UUID.randomUUID(), lawal = UUID.randomUUID(), adeyemi = UUID.randomUUID(), management = UUID.randomUUID();
    final UUID akure = UUID.randomUUID(), lagos = UUID.randomUUID();
    PeerClient peers = mock(PeerClient.class);
    CourseAccess access = new CourseAccess(peers);

    @BeforeEach
    void setUp() {
        when(peers.semesters()).thenReturn(new Semesters(session, semester, List.of(new SemesterItem(semester, session, "2026/2027", "ACTIVE", 1,
                "First", "2026/2027 · 1st semester", null, null))));
        TaughtCourse course = new TaughtCourse(new CourseRef(csc201, "CSC 201", "Data Structures", 3, 200, 1), bello, List.of(ojo),
                List.of(new CentreFacilitator(akure, ojo)));
        when(peers.teaching(session)).thenReturn(new Teaching(new SessionRef(session, "2026/2027"), List.of(course)));
        when(peers.grading(session)).thenReturn(new Grading(new Rules(30, 70), List.of(), List.of(new CourseHome(csc201, "CSC 201", department, List.of()))));
        when(peers.staff("HOD")).thenReturn(List.of(new StaffMember(adeyemi, "Prof. Kehinde Adeyemi", "ACTIVE",
                List.of(new StaffRole("HOD", "DEPARTMENT", department)))));
    }

    @Test
    void theLecturerSetsAndMarksEveryGroup() {
        CourseAccess.CourseSeat seat = access.seat(user(bello, Role.LECTURER), csc201);

        CourseAccess.requireLecturer(seat);
        assertThat(seat.marks(lagos)).isTrue();
    }

    @Test
    void theFacilitatorMarksOnlyHisCentreAndCannotSetWork() {
        CourseAccess.CourseSeat seat = access.seat(user(ojo, Role.FACILITATOR), csc201);

        assertThat(seat.centreIds()).isEqualTo(Set.of(akure));
        CourseAccess.requireMarker(seat, akure, "Adeola Okafor", "Akure Study Centre");
        assertThatThrownBy(() -> CourseAccess.requireMarker(seat, lagos, "Bola Ojo", "Lagos (Ikeja)"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("not_your_group");
        assertThatThrownBy(() -> CourseAccess.requireLecturer(seat)).extracting("code").isEqualTo("lecturer_only");
    }

    @Test
    void theHodAndManagementReadButChangeNothing() {
        CourseAccess.CourseSeat hod = access.seat(user(adeyemi, Role.HOD), csc201);
        CourseAccess.CourseSeat readOnly = access.seat(user(management, Role.MANAGEMENT), csc201);

        assertThat(hod.seat()).isEqualTo(CourseAccess.Seat.VIEWER);
        assertThatThrownBy(() -> CourseAccess.requireLecturer(hod)).extracting("code").isEqualTo("read_only");
        assertThatThrownBy(() -> CourseAccess.requireMarker(readOnly, akure, "Adeola Okafor", "Akure")).extracting("code").isEqualTo("read_only");
    }

    @Test
    void anotherLecturerAndAnotherDepartmentsHodAreRefused() {
        UUID otherHod = UUID.randomUUID();

        assertThatThrownBy(() -> access.seat(user(lawal, Role.LECTURER), csc201)).extracting("code").isEqualTo("not_your_course");
        assertThatThrownBy(() -> access.seat(user(otherHod, Role.HOD), csc201)).extracting("code").isEqualTo("not_your_department");
        assertThatThrownBy(() -> access.seat(user(bello, Role.STUDENT), csc201)).extracting("code").isEqualTo("forbidden");
    }

    @Test
    void aCourseOfAnotherUniversityIsNotFound() {
        UUID elsewhere = UUID.randomUUID();

        assertThatThrownBy(() -> access.seat(user(management, Role.MANAGEMENT), elsewhere)).extracting("code").isEqualTo("not_found");
    }

    @Test
    void theCaTotalComesFromTheGradingRules() {
        assertThat(access.caTotal(csc201, session)).isEqualTo(30);
    }

    static CurrentUser user(UUID id, Role role) {
        SessionData data = new SessionData();
        data.userId = id;
        data.tenantId = UUID.randomUUID();
        return new CurrentUser("session", data, role, List.of());
    }
}
