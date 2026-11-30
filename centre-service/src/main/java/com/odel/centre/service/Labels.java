package com.odel.centre.service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Sat 13 Feb", "10:00 am", "Sat 13 Feb · 10:00 am – 12:00 pm", "16 days ago". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.UK);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    public static String day(LocalDate d) {
        return d == null ? null : DAY.format(d);
    }

    /** "9 Feb". */
    public static String shortDay(Instant t) {
        return t == null ? null : SHORT.format(t.atZone(LAGOS));
    }

    /** "4 Dec 2026". */
    public static String fullDay(Instant t) {
        return t == null ? null : FULL.format(t.atZone(LAGOS));
    }

    public static String time(Instant t) {
        return t == null ? null : TIME.format(t.atZone(LAGOS)).toLowerCase(Locale.UK);
    }

    public static LocalDate date(Instant t) {
        return t.atZone(LAGOS).toLocalDate();
    }

    public static LocalTime localTime(Instant t) {
        return t.atZone(LAGOS).toLocalTime();
    }

    public static Instant at(LocalDate d, LocalTime t) {
        return ZonedDateTime.of(d, t, LAGOS).toInstant();
    }

    /** "Sat 13 Feb · 10:00 am". */
    public static String at(Instant t) {
        return t == null ? null : DAY.format(t.atZone(LAGOS)) + " · " + time(t);
    }

    /** "Sat 13 Feb · 10:00 am – 12:00 pm". */
    public static String when(Instant start, Instant end) {
        return DAY.format(start.atZone(LAGOS)) + " · " + time(start) + " – " + time(end);
    }

    /** "Today", "Yesterday", "16 days ago", "Never". */
    public static String lastActive(Instant then, Instant now) {
        if (then == null) return "Never";
        long days = Duration.between(date(then).atStartOfDay(), date(now).atStartOfDay()).toDays();
        if (days <= 0) return "Today";
        if (days == 1) return "Yesterday";
        return days + " days ago";
    }

    public static String level(int level) {
        return level + " level";
    }
}
