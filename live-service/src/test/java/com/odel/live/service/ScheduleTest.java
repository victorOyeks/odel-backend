package com.odel.live.service;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleTest {
    @Test
    void weeklyUntilADate() {
        List<LocalDate> d = Schedule.dates(LocalDate.of(2027, 2, 11), true, LocalDate.of(2027, 4, 8));
        assertThat(d).hasSize(9).startsWith(LocalDate.of(2027, 2, 11)).endsWith(LocalDate.of(2027, 4, 8));
        assertThat(d).allMatch(x -> x.getDayOfWeek() == DayOfWeek.THURSDAY);
        assertThat(Schedule.dates(LocalDate.of(2027, 2, 11), true, LocalDate.of(2027, 4, 7))).hasSize(8);
        assertThat(Schedule.dates(LocalDate.of(2027, 2, 11), false, LocalDate.of(2027, 4, 8))).containsExactly(LocalDate.of(2027, 2, 11));
        assertThat(Schedule.dates(LocalDate.of(2027, 2, 11), true, LocalDate.of(2027, 2, 11))).hasSize(1);
        assertThat(Schedule.dates(LocalDate.of(2027, 1, 1), true, LocalDate.of(2028, 1, 1))).hasSize(Schedule.MAX_CLASSES + 1);
    }

    @Test
    void timesAreLagosTime() {
        assertThat(Schedule.start(LocalDate.of(2027, 2, 11), LocalTime.of(18, 0))).isEqualTo(Instant.parse("2027-02-11T17:00:00Z"));
        assertThat(Schedule.rrule(9)).isEqualTo("RRULE:FREQ=WEEKLY;COUNT=9");
    }

    @Test
    void movingLaterClassesToAnotherDayOfTheSameWeek() {
        assertThat(Schedule.sameWeek(LocalDate.of(2027, 2, 11), DayOfWeek.FRIDAY)).isEqualTo(LocalDate.of(2027, 2, 12));
        assertThat(Schedule.sameWeek(LocalDate.of(2027, 2, 11), DayOfWeek.MONDAY)).isEqualTo(LocalDate.of(2027, 2, 8));
        assertThat(Schedule.sameWeek(LocalDate.of(2027, 2, 14), DayOfWeek.SATURDAY)).as("Sunday's week").isEqualTo(LocalDate.of(2027, 2, 13));
    }

    @Test
    void labels() {
        Instant a = Instant.parse("2027-02-11T17:00:00Z"), b = Instant.parse("2027-02-11T18:00:00Z");
        assertThat(Labels.when(a, b)).isEqualTo("Thu 11 Feb · 6:00–7:00 pm");
        assertThat(Labels.when(Instant.parse("2027-02-13T10:30:00Z"), Instant.parse("2027-02-13T11:30:00Z"))).isEqualTo("Sat 13 Feb · 11:30 am–12:30 pm");
        assertThat(Labels.at(a)).isEqualTo("Thu 11 Feb · 6:00 pm");
        assertThat(Labels.until(LocalDate.of(2027, 4, 8), 9)).isEqualTo("8 Apr · 9 classes");
        assertThat(Labels.range(LocalDate.of(2027, 2, 8), LocalDate.of(2027, 2, 14))).isEqualTo("8 – 14 Feb");
        assertThat(Labels.minutes(62)).isEqualTo("1 h 2 min");
        assertThat(Notifier.joinAs("Adeola Okafor", "WU/ODL/24/0153")).isEqualTo("Adeola Okafor 24/0153");
    }
}
