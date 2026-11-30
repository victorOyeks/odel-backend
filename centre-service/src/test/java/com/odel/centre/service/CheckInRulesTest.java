package com.odel.centre.service;

import com.odel.centre.entity.SessionStudent;
import com.odel.centre.entity.SessionStudent.Mark;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** The rotating check-in QR and code (signed, 20-second windows, the one before accepted) and the attendance rules. */
class CheckInRulesTest {
    final String key = CheckInCodes.newKey();
    final UUID session = UUID.randomUUID();

    @Test
    void tokenCarriesTheSessionAndWindowAndOnlyTheServerCanSignIt() {
        Instant t = Instant.parse("2027-02-13T09:04:07Z");
        long w = CheckInCodes.window(t, 20);
        String token = CheckInCodes.token(key, session, w);
        var d = CheckInCodes.decode(token).orElseThrow();
        assertThat(d.sessionId()).isEqualTo(session);
        assertThat(d.window()).isEqualTo(w);
        assertThat(CheckInCodes.signed(key, d)).isTrue();
        assertThat(CheckInCodes.signed(CheckInCodes.newKey(), d)).isFalse();
        // A token whose window was changed by hand no longer verifies.
        var forged = new CheckInCodes.Decoded(d.sessionId(), d.window() + 1, d.mac());
        assertThat(CheckInCodes.signed(key, forged)).isFalse();
        assertThat(CheckInCodes.decode("not-a-token")).isEmpty();
        assertThat(CheckInCodes.decode(null)).isEmpty();
        assertThat(CheckInCodes.windowEnds(w, 20)).isEqualTo(Instant.parse("2027-02-13T09:04:20Z"));
    }

    @Test
    void changesEvery20SecondsAndThePreviousWindowStillCounts() {
        long w0 = CheckInCodes.window(Instant.parse("2027-02-13T09:00:00Z"), 20);
        long w1 = CheckInCodes.window(Instant.parse("2027-02-13T09:00:19Z"), 20);
        long w2 = CheckInCodes.window(Instant.parse("2027-02-13T09:00:20Z"), 20);
        assertThat(w0).isEqualTo(w1);
        assertThat(w2).isEqualTo(w0 + 1);
        assertThat(CheckInCodes.token(key, session, w0)).isNotEqualTo(CheckInCodes.token(key, session, w2));
        assertThat(CheckInCodes.fresh(w0, w0)).isTrue();
        assertThat(CheckInCodes.fresh(w0, w0 + 1)).isTrue();
        assertThat(CheckInCodes.fresh(w0, w0 + 2)).isFalse();
        assertThat(CheckInCodes.fresh(w0 + 1, w0)).isFalse();
    }

    @Test
    void theTypedCodeIsSixUnambiguousCharacters() {
        Set<String> seen = new HashSet<>();
        for (long w = 0; w < 300; w++) {
            String c = CheckInCodes.code(key, session, w);
            assertThat(c).hasSize(6).matches("[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{6}");
            seen.add(c);
        }
        assertThat(seen.size()).isGreaterThan(290);
        assertThat(CheckInCodes.code(key, UUID.randomUUID(), 5)).isNotEqualTo(CheckInCodes.code(key, session, 5));
        assertThat(CheckInCodes.label("K7Q2MX")).isEqualTo("K7Q 2MX");
        assertThat(CheckInCodes.normalise(" k7q-2mx ")).isEqualTo("K7Q2MX");
        assertThat(CheckInCodes.normalise("k7q 2mx")).isEqualTo("K7Q2MX");
        assertThat(CheckInCodes.normalise("K7Q2M0")).isNull();
        assertThat(CheckInCodes.normalise("K7Q2M")).isNull();
    }

    @Test
    void lateAfterTheLateMinute() {
        Instant start = Instant.parse("2027-02-13T09:00:00Z");
        assertThat(AttendanceRules.checkInMark(start.minusSeconds(600), start, 15)).isEqualTo(Mark.PRESENT);
        assertThat(AttendanceRules.checkInMark(start.plusSeconds(15 * 60), start, 15)).isEqualTo(Mark.PRESENT);
        assertThat(AttendanceRules.checkInMark(start.plusSeconds(15 * 60 + 1), start, 15)).isEqualTo(Mark.LATE);
        assertThat(AttendanceRules.tooEarly(start.minusSeconds(3601), start)).isTrue();
        assertThat(AttendanceRules.tooEarly(start.minusSeconds(3600), start)).isFalse();
    }

    @Test
    void anOlderOfflineTickNeverUndoesALaterMarkAndASavedRegisterOnlyFillsGaps() {
        Instant t = Instant.parse("2027-02-13T09:10:00Z");
        assertThat(AttendanceRules.offlineWins(null, null, false, t)).isTrue();
        assertThat(AttendanceRules.offlineWins(null, null, true, t)).isTrue();
        assertThat(AttendanceRules.offlineWins(Mark.PRESENT, t, false, t.minusSeconds(60))).isFalse();
        assertThat(AttendanceRules.offlineWins(Mark.PRESENT, t, false, t.plusSeconds(60))).isTrue();
        assertThat(AttendanceRules.offlineWins(Mark.PRESENT, t, true, t.plusSeconds(60))).isFalse();
        Instant now = Instant.parse("2027-02-13T10:00:00Z");
        assertThat(AttendanceRules.clamp(now.plusSeconds(999), t, now)).isEqualTo(now);
        assertThat(AttendanceRules.clamp(t.minusSeconds(999), t, now)).isEqualTo(t);
        assertThat(AttendanceRules.clamp(null, t, now)).isEqualTo(now);
    }

    @Test
    void counts() {
        List<SessionStudent> l = new ArrayList<>();
        for (Mark m : new Mark[]{Mark.PRESENT, Mark.PRESENT, Mark.LATE, Mark.ABSENT, null, null}) {
            SessionStudent x = new SessionStudent();
            x.setMark(m);
            l.add(x);
        }
        var c = AttendanceRules.counts(l);
        assertThat(c.present()).isEqualTo(2);
        assertThat(c.late()).isEqualTo(1);
        assertThat(c.absent()).isEqualTo(1);
        assertThat(c.notMarked()).isEqualTo(2);
        assertThat(c.attended()).isEqualTo(3);
    }
}
