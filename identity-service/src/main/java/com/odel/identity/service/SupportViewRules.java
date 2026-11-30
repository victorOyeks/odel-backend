package com.odel.identity.service;

import java.time.Duration;
import java.time.Instant;

/** The rules of a support view: how long it may last, when it counts as ended, and what the reason and ticket must hold. */
public final class SupportViewRules {
    public static final int DEFAULT_MINUTES = 30;
    public static final int MIN_MINUTES = 5;
    public static final int MAX_MINUTES = 30;
    public static final int MIN_REASON = 10;

    private SupportViewRules() {}

    /** The length asked for, kept between 5 and 30 minutes (30 when none is given). */
    public static int minutes(Integer asked) {
        if (asked == null) {
            return DEFAULT_MINUTES;
        }
        if (asked < MIN_MINUTES) {
            return MIN_MINUTES;
        }
        return Math.min(asked, MAX_MINUTES);
    }

    /** ACTIVE until it is ended by hand or its time runs out (EXPIRED); ENDED when ended by hand. */
    public static String status(Instant expiresAt, Instant endedAt, Instant now) {
        if (endedAt != null && !endedAt.isAfter(expiresAt)) {
            return "ENDED";
        }
        if (!now.isBefore(expiresAt)) {
            return "EXPIRED";
        }
        return "ACTIVE";
    }

    /** Whole minutes left, rounded up (a view with 20 seconds left shows "1 minute"); 0 once over. */
    public static long minutesLeft(Instant expiresAt, Instant now) {
        if (!now.isBefore(expiresAt)) {
            return 0;
        }
        long seconds = Duration.between(now, expiresAt).getSeconds();
        return (seconds + 59) / 60;
    }

    /** A reason must say why in words: at least 10 characters once trimmed. */
    public static boolean reasonOk(String reason) {
        return reason != null && reason.trim().length() >= MIN_REASON;
    }

    /** A ticket reference such as TK-2047: 3 to 60 characters. */
    public static boolean ticketOk(String ticket) {
        if (ticket == null) {
            return false;
        }
        String trimmed = ticket.trim();
        return trimmed.length() >= 3 && trimmed.length() <= 60;
    }
}
