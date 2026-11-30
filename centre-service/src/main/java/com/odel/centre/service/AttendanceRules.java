package com.odel.centre.service;

import com.odel.centre.entity.SessionStudent;
import com.odel.centre.entity.SessionStudent.Mark;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Pure attendance rules: present or late, the counter, which offline mark wins, when the register can be marked. */
public final class AttendanceRules {
    /** The register can be marked (and check-in opened) from this long before the start. */
    public static final Duration EARLY = Duration.ofMinutes(60);

    private AttendanceRules() {}

    public record Counts(int present, int late, int absent, int notMarked) {
        public int attended() {
            return present + late;
        }
    }

    public static Counts counts(Collection<SessionStudent> list) {
        int p = 0, l = 0, a = 0, n = 0;
        for (SessionStudent x : list) {
            if (x.getMark() == null) n++;
            else switch (x.getMark()) {
                case PRESENT -> p++;
                case LATE -> l++;
                case ABSENT -> a++;
            }
        }
        return new Counts(p, l, a, n);
    }

    /** A check-in after the late minute is LATE. */
    public static Mark checkInMark(Instant at, Instant startsAt, int lateAfterMinutes) {
        return at.isAfter(startsAt.plus(Duration.ofMinutes(lateAfterMinutes))) ? Mark.LATE : Mark.PRESENT;
    }

    public static boolean tooEarly(Instant now, Instant startsAt) {
        return now.isBefore(startsAt.minus(EARLY));
    }

    /**
     * Does an offline mark made at {@code markedAt} replace what is there? Only a mark made later than the one held (a QR check-in
     * made while the coordinator's laptop was offline is never undone by an older tick); after the register is saved only gaps fill.
     */
    public static boolean offlineWins(Mark existing, Instant existingAt, boolean saved, Instant markedAt) {
        if (existing == null) return true;
        if (saved) return false;
        return existingAt == null || markedAt.isAfter(existingAt);
    }

    /** A time the browser says a tick was made, kept within [created, now] so a wrong phone clock cannot reorder marks far away. */
    public static Instant clamp(Instant markedAt, Instant floor, Instant now) {
        if (markedAt == null || markedAt.isAfter(now)) return now;
        if (floor != null && markedAt.isBefore(floor)) return floor;
        return markedAt;
    }

    public static Mark parse(String mark) {
        if (mark == null || mark.isBlank()) return null;
        try {
            return Mark.valueOf(mark.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw com.odel.common.ApiException.fields(org.springframework.http.HttpStatus.BAD_REQUEST, "invalid", "Check the marks.",
                    Map.of("mark", "Use PRESENT, LATE or ABSENT."));
        }
    }
}
