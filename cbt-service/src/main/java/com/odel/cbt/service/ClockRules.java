package com.odel.cbt.service;

import java.time.Duration;
import java.time.Instant;

/**
 * The server's exam clock (pure). A candidate's exam ends at: the room's start + the duration + the room's pauses (a running pause counts
 * until it ends) + the room's extra time + her extra time + her own pauses (power cut credited on return, or a move). A late sign-in does
 * not move the end: "your time ends with the room".
 */
public final class ClockRules {
    private ClockRules() {}

    public enum Status { WAITING, RUNNING, PAUSED, ENDED }

    public record Room(Instant startedAt, int durationMinutes, int pausedSeconds, Instant pausedAt, int extraMinutes, Instant endedAt) {}

    public record Person(int extraMinutes, int pausedSeconds, Instant pausedAt, boolean submitted) {}

    public record Clock(Status status, Instant startedAt, Instant endsAt, long remainingSeconds, boolean fiveMinutes) {}

    public static final Duration FIVE_MINUTES = Duration.ofMinutes(5);

    /** When her exam ends, seen at {@code now} (null before the room starts). */
    public static Instant endsAt(Room room, Person p, Instant now) {
        if (room.startedAt() == null) return null;
        long secs = room.durationMinutes() * 60L + room.pausedSeconds() + room.extraMinutes() * 60L;
        if (room.pausedAt() != null) secs += Math.max(0, Duration.between(room.pausedAt(), now).getSeconds());
        if (p != null) {
            secs += p.extraMinutes() * 60L + p.pausedSeconds();
            if (p.pausedAt() != null) secs += Math.max(0, Duration.between(p.pausedAt(), now).getSeconds());
        }
        return room.startedAt().plusSeconds(secs);
    }

    public static Clock clock(Room room, Person p, Instant now) {
        if (room.startedAt() == null) return new Clock(Status.WAITING, null, null, room.durationMinutes() * 60L, false);
        Instant end = endsAt(room, p, now);
        long left = Math.max(0, Duration.between(now, end).getSeconds());
        boolean over = left == 0 || (p != null && p.submitted()) || (room.endedAt() != null && !now.isBefore(room.endedAt()));
        if (over) return new Clock(Status.ENDED, room.startedAt(), end, 0, false);
        boolean paused = room.pausedAt() != null || (p != null && p.pausedAt() != null);
        return new Clock(paused ? Status.PAUSED : Status.RUNNING, room.startedAt(), end, left, left <= FIVE_MINUTES.getSeconds());
    }

    /**
     * Time given back when she signs in again after a break (a power cut or a closed browser): from the last time the server heard from
     * her until now, at most what is left of the automatic allowance. Nothing while the room itself was paused (already counted).
     */
    public static int credit(Instant lastContact, Instant now, int alreadyCreditedSeconds, int maxAutoPauseMinutes, int graceSeconds) {
        if (lastContact == null) return 0;
        long gap = Duration.between(lastContact, now).getSeconds() - graceSeconds;
        if (gap <= 0) return 0;
        long left = Math.max(0, maxAutoPauseMinutes * 60L - alreadyCreditedSeconds);
        return (int) Math.min(gap, left);
    }
}
