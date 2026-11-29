package com.odel.live.service;

import java.time.Duration;
import java.time.Instant;

/** When the two reminders are due, and when Join is on. */
public final class Reminders {
    public static final Duration DAY = Duration.ofHours(24), SOON = Duration.ofMinutes(30), JOIN = Duration.ofMinutes(10);

    private Reminders() {}

    /** From 24 hours before until 30 minutes before, once, unless skipped (told less than 24 hours ahead). */
    public static boolean dayDue(Instant now, Instant start, Instant sentAt, boolean skipped) {
        return sentAt == null && !skipped && !now.isBefore(start.minus(DAY)) && now.isBefore(start.minus(SOON));
    }

    /** From 30 minutes before until the start, once. */
    public static boolean soonDue(Instant now, Instant start, Instant sentAt) {
        return sentAt == null && !now.isBefore(start.minus(SOON)) && now.isBefore(start);
    }

    /** Students told about the class (new or moved) less than 24 hours before it: that message stands in for the day-before reminder. */
    public static boolean skipDay(Instant toldAt, Instant start) {
        return toldAt != null && toldAt.isAfter(start.minus(DAY));
    }

    public static Instant joinOpensAt(Instant start) {
        return start.minus(JOIN);
    }

    public static boolean joinOpen(Instant now, Instant start, Instant end) {
        return !now.isBefore(joinOpensAt(start)) && now.isBefore(end);
    }
}
