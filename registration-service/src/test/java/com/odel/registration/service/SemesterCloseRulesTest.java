package com.odel.registration.service;

import com.odel.registration.dto.CloseDtos.CloseCourse;
import com.odel.registration.dto.PeerDtos.SemesterInfo;
import com.odel.registration.entity.RegistrationCourse;
import com.odel.registration.entity.RegistrationRequest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** B11: a closed semester is never the default one, and the close data counts courses and pending requests. */
class SemesterCloseRulesTest {
    SemesterInfo semester(int number, String status, boolean window) {
        LocalDate opens = null;
        LocalDate closes = null;
        if (window) {
            opens = LocalDate.of(2027, 2, 2);
            closes = LocalDate.of(2027, 2, 16);
        }
        return new SemesterInfo(UUID.randomUUID(), UUID.randomUUID(), "2026/2027", "ACTIVE", number, "x", null, null, opens, closes, null, status);
    }

    @Test
    void aClosedSemesterIsSkipped() {
        SemesterInfo first = semester(1, "CLOSED", true);
        SemesterInfo second = semester(2, "OPEN", true);
        assertThat(CalendarService.openWithWindow(List.of(first, second))).containsExactly(second);
        assertThat(CalendarService.firstNotClosed(List.of(first, semester(2, "OPEN", false))).number()).isEqualTo(2);
        SemesterInfo secondClosed = semester(2, "CLOSED", true);
        assertThat(CalendarService.firstNotClosed(List.of(first, secondClosed))).isEqualTo(secondClosed);
        assertThat(CalendarService.closedMessage(first)).isEqualTo("2026/2027 · 1st semester is closed, so registrations can no longer change. "
                + "Your registered courses and slip stay as they are.");
    }

    @Test
    void oldSemesterInfoWithoutAStatusCountsAsOpen() {
        SemesterInfo old = semester(1, null, true);
        assertThat(CalendarService.openWithWindow(List.of(old))).containsExactly(old);
    }

    RegistrationCourse course(UUID courseId, String code) {
        RegistrationCourse course = new RegistrationCourse();
        course.setCourseId(courseId);
        course.setCode(code);
        course.setTitle(code + " title");
        return course;
    }

    @Test
    void coursesAreCountedOncePerStudent() {
        UUID csc = UUID.randomUUID();
        UUID sta = UUID.randomUUID();
        List<CloseCourse> counts = CloseDataService.courseCounts(List.of(course(sta, "STA 201"), course(csc, "CSC 201"), course(csc, "CSC 201")));
        assertThat(counts).extracting(CloseCourse::code).containsExactly("CSC 201", "STA 201");
        assertThat(counts.get(0).students()).isEqualTo(2);
    }

    @Test
    void onlyPendingRequestsOfTheKindCount() {
        RegistrationRequest late = new RegistrationRequest();
        late.setKind(RegistrationRequest.Kind.LATE);
        late.setStatus(RegistrationRequest.Status.PENDING);
        RegistrationRequest decided = new RegistrationRequest();
        decided.setKind(RegistrationRequest.Kind.LATE);
        decided.setStatus(RegistrationRequest.Status.APPROVED);
        RegistrationRequest change = new RegistrationRequest();
        change.setKind(RegistrationRequest.Kind.CHANGE);
        change.setStatus(RegistrationRequest.Status.PENDING);
        assertThat(CloseDataService.pending(List.of(late, decided, change), RegistrationRequest.Kind.LATE)).isEqualTo(1);
        assertThat(CloseDataService.pending(List.of(late, decided, change), RegistrationRequest.Kind.CHANGE)).isEqualTo(1);
    }
}
