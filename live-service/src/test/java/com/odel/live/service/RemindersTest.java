package com.odel.live.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RemindersTest {
    final Instant start = Instant.parse("2027-02-11T17:00:00Z"), end = start.plus(Duration.ofHours(1));

    Instant before(long minutes) {
        return start.minus(Duration.ofMinutes(minutes));
    }

    @Test
    void theDayBeforeReminder() {
        assertThat(Reminders.dayDue(before(24 * 60 + 1), start, null, false)).isFalse();
        assertThat(Reminders.dayDue(before(24 * 60), start, null, false)).isTrue();
        assertThat(Reminders.dayDue(before(60), start, null, false)).isTrue();
        assertThat(Reminders.dayDue(before(30), start, null, false)).as("the 30-minute one takes over").isFalse();
        assertThat(Reminders.dayDue(before(600), start, before(700), false)).as("sent once").isFalse();
        assertThat(Reminders.dayDue(before(600), start, null, true)).as("skipped").isFalse();
    }

    @Test
    void theThirtyMinuteReminder() {
        assertThat(Reminders.soonDue(before(31), start, null, false)).isFalse();
        assertThat(Reminders.soonDue(before(30), start, null, false)).isTrue();
        assertThat(Reminders.soonDue(before(1), start, null, false)).isTrue();
        assertThat(Reminders.soonDue(start, start, null, false)).isFalse();
        assertThat(Reminders.soonDue(before(10), start, before(29), false)).isFalse();
    }

    @Test
    void aReminderWhoseTimeHasPassedIsSkippedNotSentLate() {
        assertThat(Reminders.soonDue(before(25), start, null, true)).isFalse();
        assertThat(Reminders.skipSoon(before(25), start)).as("scheduled 25 minutes ahead").isTrue();
        assertThat(Reminders.skipSoon(before(30), start)).isTrue();
        assertThat(Reminders.skipSoon(before(31), start)).isFalse();
        com.odel.live.entity.LiveClass c = new com.odel.live.entity.LiveClass();
        c.setStartsAt(start);
        Reminders.skipPassed(c, before(25));
        assertThat(c.isReminderDaySkipped()).isTrue();
        assertThat(c.isReminderSoonSkipped()).isTrue();
        com.odel.live.entity.LiveClass later = new com.odel.live.entity.LiveClass();
        later.setStartsAt(start);
        Reminders.skipPassed(later, before(3 * 60));
        assertThat(later.isReminderDaySkipped()).isTrue();
        assertThat(later.isReminderSoonSkipped()).as("its time is still to come").isFalse();
    }

    @Test
    void toldLessThanADayAheadSkipsTheDayBefore() {
        assertThat(Reminders.skipDay(before(5 * 60), start)).isTrue();
        assertThat(Reminders.skipDay(before(3 * 24 * 60), start)).isFalse();
        assertThat(Reminders.skipDay(null, start)).isFalse();
    }

    @Test
    void joinIsOnFromTenMinutesBeforeUntilTheEnd() {
        assertThat(Reminders.joinOpen(before(11), start, end)).isFalse();
        assertThat(Reminders.joinOpen(before(10), start, end)).isTrue();
        assertThat(Reminders.joinOpen(start.plus(Duration.ofMinutes(59)), start, end)).isTrue();
        assertThat(Reminders.joinOpen(end, start, end)).as("joining after the end").isFalse();
        assertThat(Reminders.joinOpensAt(start)).isEqualTo(before(10));
    }
}
