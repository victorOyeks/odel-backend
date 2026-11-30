package com.odel.support.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English times in Lagos: "Mon 15 Feb · 10:12 am", "Tue 23 Feb", "16 days ago". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    /** "Mon 15 Feb · 10:12 am". */
    public static String at(Instant time) {
        if (time == null) {
            return null;
        }
        return DAY.format(time.atZone(LAGOS)) + " · " + TIME.format(time.atZone(LAGOS)).toLowerCase(Locale.UK);
    }

    /** "Tue 23 Feb". */
    public static String day(Instant time) {
        if (time == null) {
            return null;
        }
        return DAY.format(time.atZone(LAGOS));
    }

    /** "Today", "Yesterday", "16 days ago", "Never". */
    public static String lastActive(Instant then, Instant now) {
        if (then == null) {
            return "Never";
        }
        LocalDate thenDay = then.atZone(LAGOS).toLocalDate();
        LocalDate today = now.atZone(LAGOS).toLocalDate();
        long days = Duration.between(thenDay.atStartOfDay(), today.atStartOfDay()).toDays();
        if (days <= 0) {
            return "Today";
        }
        if (days == 1) {
            return "Yesterday";
        }
        return days + " days ago";
    }
}
