package com.odel.cbt.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ClockRulesTest {
    final Instant start = Instant.parse("2027-04-12T08:00:00Z"); // 9:00 am Lagos

    ClockRules.Room room(int paused, Instant pausedAt, int extra) {
        return new ClockRules.Room(start, 90, paused, pausedAt, extra, null);
    }

    @Test
    void beforeTheStartTheClockWaits() {
        var k = ClockRules.clock(new ClockRules.Room(null, 90, 0, null, 0, null), null, start);
        assertThat(k.status()).isEqualTo(ClockRules.Status.WAITING);
        assertThat(k.remainingSeconds()).isEqualTo(90 * 60);
    }

    @Test
    void aLateSignInEndsWithTheRoom() {
        var p = new ClockRules.Person(0, 0, null, false);
        assertThat(ClockRules.endsAt(room(0, null, 0), p, start.plusSeconds(25 * 60))).isEqualTo(start.plusSeconds(90 * 60));
    }

    @Test
    void roomPausesAndExtraTimeAndHerOwnPausesAllMoveTheEnd() {
        // power cut 9:47 – 9:56 (9 min) and 15 minutes added for the room: ends 10:45 + 9 + 15 = 11:09
        var r = room(9 * 60, null, 15);
        var p = new ClockRules.Person(5, 120, null, false);
        assertThat(ClockRules.endsAt(r, null, start)).isEqualTo(start.plusSeconds((90 + 9 + 15) * 60));
        assertThat(ClockRules.endsAt(r, p, start)).isEqualTo(start.plusSeconds((90 + 9 + 15 + 5) * 60 + 120));
    }

    @Test
    void whilePausedTheRemainingTimeStandsStill() {
        Instant pausedAt = start.plusSeconds(47 * 60);
        var r = room(0, pausedAt, 0);
        var a = ClockRules.clock(r, null, pausedAt.plusSeconds(60));
        var b = ClockRules.clock(r, null, pausedAt.plusSeconds(600));
        assertThat(a.status()).isEqualTo(ClockRules.Status.PAUSED);
        assertThat(a.remainingSeconds()).isEqualTo(b.remainingSeconds()).isEqualTo(43 * 60);
        // a candidate paused (moved) stands still too, the room keeps running for the others
        var moved = new ClockRules.Person(0, 0, start.plusSeconds(60 * 60), false);
        var m1 = ClockRules.clock(room(0, null, 0), moved, start.plusSeconds(61 * 60));
        var m2 = ClockRules.clock(room(0, null, 0), moved, start.plusSeconds(70 * 60));
        assertThat(m1.remainingSeconds()).isEqualTo(m2.remainingSeconds()).isEqualTo(30 * 60);
    }

    @Test
    void fiveMinutesLeftAndTimeUp() {
        var k = ClockRules.clock(room(0, null, 0), null, start.plusSeconds(86 * 60));
        assertThat(k.fiveMinutes()).isTrue();
        assertThat(ClockRules.clock(room(0, null, 0), null, start.plusSeconds(91 * 60)).status()).isEqualTo(ClockRules.Status.ENDED);
        assertThat(ClockRules.clock(room(0, null, 0), new ClockRules.Person(0, 0, null, true), start.plusSeconds(60)).status()).isEqualTo(ClockRules.Status.ENDED);
    }

    @Test
    void timeGivenBackAfterAPowerCutIsCappedAndIgnoresAQuickReload() {
        Instant last = start.plusSeconds(20 * 60);
        assertThat(ClockRules.credit(last, last.plusSeconds(10), 0, 30, 15)).isZero();
        assertThat(ClockRules.credit(last, last.plusSeconds(10 * 60 + 15), 0, 30, 15)).isEqualTo(600);
        assertThat(ClockRules.credit(last, last.plusSeconds(3600), 0, 30, 15)).isEqualTo(1800);
        assertThat(ClockRules.credit(last, last.plusSeconds(3600), 1500, 30, 15)).isEqualTo(300);
        assertThat(ClockRules.credit(null, last, 0, 30, 15)).isZero();
    }
}
