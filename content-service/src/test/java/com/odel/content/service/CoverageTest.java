package com.odel.content.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CoverageTest {
    @Test
    void playingMarksTheStretchesWatched() {
        String b = Coverage.mark(null, 100, 0, 30);
        assertThat(b).isEqualTo("1110000000");
        assertThat(Coverage.percent(b)).isEqualTo(30);
    }

    @Test
    void aBeatCountsAtMostSixtySecondsAndSeekingCountsNothing() {
        String b = Coverage.mark(null, 600, 0, 600);   // one beat claiming the whole video
        assertThat(Coverage.percent(b)).isEqualTo(10);
        assertThat(Coverage.watched(0, 600)).isEqualTo(60);
        assertThat(Coverage.mark(b, 600, 300, 300)).isEqualTo(b);   // a jump: from == to
        assertThat(Coverage.watched(300, 290)).isZero();
    }

    @Test
    void doneAtNinetyPercentNotBefore() {
        String b = null;
        for (int t = 0; t < 1080; t += 30) b = Coverage.mark(b, 1084, t, t + 30);   // 18 min of an 18:04 video
        assertThat(Coverage.percent(b)).isBetween(90, 100);
        assertThat(Coverage.done(b)).isTrue();
        String part = null;
        for (int t = 0; t < 900; t += 30) part = Coverage.mark(part, 1084, t, t + 30);
        assertThat(Coverage.done(part)).isFalse();
    }

    @Test
    void theShortLastStretchCountsWhenPlayedToTheEnd() {
        String b = Coverage.mark(null, 25, 0, 20);
        assertThat(b).isEqualTo("110");
        assertThat(Coverage.mark(b, 25, 20, 25)).isEqualTo("111");
    }

    @Test
    void outOfRangeIsClamped() {
        assertThat(Coverage.mark(null, 30, -10, 14)).isEqualTo("100");   // 10–14 is under half of the second stretch
        assertThat(Coverage.mark("1", 30, 25, 99)).isEqualTo("101");
    }

    @Test
    void playingAtAnySpeedToTheEndIsDone() {
        // the web beats every 20 s of wall time; at speed x a beat covers 20·x seconds of video
        for (double speed : new double[] {1, 1.25, 1.5, 2}) {
            String b = null; int t = 0; int step = (int) Math.round(20 * speed);
            while (t < 120) { int to = Math.min(120, t + step); b = Coverage.mark(b, 120, t, to, Coverage.cap(20)); t = to; }
            assertThat(Coverage.done(b)).as("speed " + speed).isTrue();
            assertThat(Coverage.percent(b)).as("speed " + speed).isEqualTo(100);
        }
    }

    @Test
    void theCapFollowsWallTimeAtTheFastestSpeed() {
        assertThat(Coverage.cap(0)).isEqualTo(60);
        assertThat(Coverage.cap(20)).isEqualTo(60);          // 20 s at 2x = 40 s (+15) is under the one-minute floor
        assertThat(Coverage.cap(90)).isEqualTo(195);         // a late beat at 2x still counts what was played
        assertThat(Coverage.cap(100_000)).isEqualTo(Coverage.MAX_BEAT_CEILING);
        assertThat(Coverage.watched(0, 150, Coverage.cap(90))).isEqualTo(150);
    }

    @Test
    void seekingToTheEndIsNotDone() {
        String b = Coverage.mark(null, 120, 0, 10, Coverage.cap(20));
        b = Coverage.mark(b, 120, 115, 120, Coverage.cap(5));   // jumped to the end and let the last 5 s play
        assertThat(Coverage.done(b)).isFalse();
    }

    @Test
    void jumpingNearTheEndOfAShortClipIsNotDone() {
        String b = Coverage.mark(null, 20, 0, 7, Coverage.cap(7));     // watched 7 s
        b = Coverage.mark(b, 20, 18, 20, Coverage.cap(2));             // jumped to 0:18, let it finish
        assertThat(b).isEqualTo("10");
        assertThat(Coverage.done(b)).isFalse();
    }

    @Test
    void finishedAndLabels() {
        assertThat(Coverage.finished(120, 120)).isTrue();
        assertThat(Coverage.finished(111, 120)).isTrue();    // last 10 s
        assertThat(Coverage.finished(60, 120)).isFalse();
        assertThat(Coverage.finished(1030, 1084)).isTrue();  // 95 %
        assertThat(Coverage.watchedLabel(Coverage.coveredSeconds(67, 120), 120)).isEqualTo("1 min 20 s of 2 min watched");
    }
}
