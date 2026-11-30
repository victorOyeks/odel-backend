package com.odel.live.service;

import com.odel.live.entity.Attendance;
import com.odel.live.entity.LiveClass;
import com.odel.live.repository.AttendanceRepository;
import com.odel.live.repository.ClassRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** reporting-service's live feed: only classes with attendance taken count; cancelled ones never; present / total per student per course. */
class ReportingFeedTest {
    final ClassRepository classes = mock(ClassRepository.class);
    final AttendanceRepository attendance = mock(AttendanceRepository.class);
    final ReportingFeed feed = new ReportingFeed(classes, attendance);
    final UUID course = UUID.randomUUID(), adeola = UUID.randomUUID();

    LiveClass cls(String start, LiveClass.Status status, LiveClass.AttendanceStatus att) {
        LiveClass c = new LiveClass();
        c.setId(UUID.randomUUID());
        c.setCourseId(course);
        c.setStartsAt(Instant.parse(start));
        c.setEndsAt(Instant.parse(start).plusSeconds(3600));
        c.setStatus(status);
        c.setAttendanceStatus(att);
        return c;
    }

    Attendance att(LiveClass c, UUID student, Attendance.Status s) {
        Attendance a = new Attendance();
        a.setClassId(c.getId());
        a.setStudentId(student);
        a.setStatus(s);
        a.setLastLeftAt(s == Attendance.Status.PRESENT ? c.getEndsAt().minusSeconds(600) : null);
        return a;
    }

    @Test
    void attendancePerStudentAndCourse() {
        LiveClass held1 = cls("2027-01-21T17:00:00Z", LiveClass.Status.SCHEDULED, LiveClass.AttendanceStatus.READY);
        LiveClass held2 = cls("2027-01-28T17:00:00Z", LiveClass.Status.SCHEDULED, LiveClass.AttendanceStatus.READY);
        LiveClass collecting = cls("2027-02-04T17:00:00Z", LiveClass.Status.SCHEDULED, LiveClass.AttendanceStatus.COLLECTING);
        LiveClass cancelled = cls("2027-02-11T17:00:00Z", LiveClass.Status.CANCELLED, LiveClass.AttendanceStatus.READY);
        when(classes.forSemester(any())).thenReturn(List.of(held1, held2, collecting, cancelled));
        when(attendance.forClasses(any())).thenReturn(List.of(att(held1, adeola, Attendance.Status.PRESENT), att(held2, adeola, Attendance.Status.ABSENT)));
        var rows = feed.attendance(UUID.randomUUID()).items();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).present()).isEqualTo(1);
        assertThat(rows.get(0).total()).isEqualTo(2);
        assertThat(rows.get(0).lastAttendedAt()).isEqualTo(held1.getEndsAt().minusSeconds(600));
        verify(attendance).forClasses(argThat(ids -> ids.size() == 2 && ids.contains(held1.getId()) && ids.contains(held2.getId())));
    }

    @Test
    void classesCarryCancelledAndAttendanceTaken() {
        LiveClass held = cls("2027-01-21T17:00:00Z", LiveClass.Status.SCHEDULED, LiveClass.AttendanceStatus.READY);
        LiveClass cancelled = cls("2027-02-11T17:00:00Z", LiveClass.Status.CANCELLED, LiveClass.AttendanceStatus.NONE);
        when(classes.forSemester(any())).thenReturn(List.of(held, cancelled));
        var rows = feed.classes(UUID.randomUUID()).items();
        assertThat(rows).extracting(ReportingFeed.ClassRow::cancelled).containsExactly(false, true);
        assertThat(rows).extracting(ReportingFeed.ClassRow::attendanceTaken).containsExactly(true, false);
    }

    @Test
    void noAttendanceTakenNoQuery() {
        when(classes.forSemester(any())).thenReturn(List.of());
        assertThat(feed.attendance(UUID.randomUUID()).items()).isEmpty();
        verifyNoInteractions(attendance);
    }
}
