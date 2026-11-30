package com.odel.assessment.service;

import java.time.Duration;
import java.time.Instant;

/**
 * The quiz clock is the server's. An attempt ends at its start plus the time limit, or at the quiz's close time if that comes first.
 * A save that arrives within a few seconds of the end still counts (it left the browser in time).
 */
public final class QuizTimer {
    static final Duration GRACE = Duration.ofSeconds(5);

    private QuizTimer() {}

    /** When an attempt started now must end. */
    public static Instant endsAt(Instant startedAt, Integer timeLimitMinutes, Instant closesAt) {
        if (timeLimitMinutes == null || timeLimitMinutes <= 0) {
            return closesAt;
        }
        Instant byLimit = startedAt.plus(Duration.ofMinutes(timeLimitMinutes));
        if (byLimit.isBefore(closesAt)) {
            return byLimit;
        }
        return closesAt;
    }

    /** Whole seconds left, never below zero. */
    public static long secondsLeft(Instant endsAt, Instant now) {
        long seconds = Duration.between(now, endsAt).getSeconds();
        return Math.max(0, seconds);
    }

    /** True once the end (and the few seconds' grace for answers already on their way) has passed. */
    public static boolean timeIsUp(Instant endsAt, Instant now) {
        return now.isAfter(endsAt.plus(GRACE));
    }
}
