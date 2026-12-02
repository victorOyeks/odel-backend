package com.odel.live.service;

import com.odel.live.entity.Attendance;
import com.odel.live.entity.Series;
import com.odel.live.service.Intervals.Span;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AttendanceRulesTest {
    static final long T = 1_800_000_000L;

    static Span min(int from, int to) {
        return new Span(T + from * 60L, T + to * 60L);
    }

    @Test
    void thirtyMinutesOrMoreIsPresent() {
        assertThat(AttendanceService.rule(45, 30)).isEqualTo(Attendance.Status.PRESENT);
        assertThat(AttendanceService.rule(30, 30)).isEqualTo(Attendance.Status.PRESENT);
        assertThat(AttendanceService.rule(29, 30)).isEqualTo(Attendance.Status.ABSENT);
        assertThat(AttendanceService.rule(20, 30)).as("stayed 20 minutes").isEqualTo(Attendance.Status.ABSENT);
        assertThat(AttendanceService.rule(0, 30)).isEqualTo(Attendance.Status.ABSENT);
    }

    @Test
    void severalJoinsAddUpAndOverlapsCountOnce() {
        assertThat(Intervals.minutes(List.of(min(0, 20), min(25, 40)))).isEqualTo(35);
        assertThat(Intervals.minutes(List.of(min(0, 20), min(10, 30)))).as("phone and laptop at once").isEqualTo(30);
        assertThat(Intervals.minutes(List.of(min(0, 15), min(15, 30)))).isEqualTo(30);
        assertThat(Intervals.minutes(List.of(new Span(T, T + 29 * 60 + 40)))).as("29:40 rounds to 30").isEqualTo(30);
        assertThat(Intervals.merge(List.of(min(25, 40), min(0, 20), min(18, 22)))).containsExactly(min(0, 22), min(25, 40));
    }

    @Test
    void intervalsAreStoredAndReadBack() {
        String s = Intervals.encode(List.of(min(0, 20), min(10, 30), min(40, 50)));
        assertThat(Intervals.decode(s)).containsExactly(min(0, 30), min(40, 50));
        assertThat(Intervals.decode(null)).isEmpty();
    }

    @Test
    void lateIsMoreThanTenMinutesAfterTheStart() {
        Instant start = Instant.ofEpochSecond(T);
        assertThat(AttendanceService.late(start.plusSeconds(600), start)).isFalse();
        assertThat(AttendanceService.late(start.plusSeconds(601), start)).isTrue();
        assertThat(AttendanceService.late(null, start)).isFalse();
    }

    @Test
    void noAttendanceSpeaksOfMeetOnlyForAMeetClass() {
        Series meet = new Series();
        meet.setMode(Series.Mode.GOOGLE_MEET);
        Series pasted = new Series();
        pasted.setMode(Series.Mode.LINK);
        assertThat(Views.notAvailableLabel(meet)).startsWith("Meet gave no attendance");
        assertThat(Views.notAvailableLabel(pasted)).doesNotContain("Meet").doesNotContain("Google")
                .isEqualTo("This class used a pasted link. Upload the participant list (CSV) from the meeting; then change any student by hand if you need to.");
    }
}
