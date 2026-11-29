package com.odel.cbt.service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Mon 12 Apr", "9:00 am", "Mon 12 Apr · 9:00 – 10:30 am". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    public static String day(LocalDate d) {
        return d == null ? null : DAY.format(d);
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

    /** "Mon 12 Apr · 9:00 am". */
    public static String at(Instant t) {
        return t == null ? null : DAY.format(t.atZone(LAGOS)) + " · " + time(t);
    }

    /** "Mon 12 Apr · 9:00 – 10:30 am" (am/pm once when both are in the same half of the day). */
    public static String when(Instant start, Instant end) {
        String a = time(start), b = time(end);
        boolean same = a.substring(a.length() - 2).equals(b.substring(b.length() - 2)) && date(start).equals(date(end));
        return DAY.format(start.atZone(LAGOS)) + " · " + (same ? a.substring(0, a.length() - 3) : a) + " – " + b;
    }

    /** "45 min", "1 h 2 min", "30 s". */
    public static String minutes(int seconds) {
        if (seconds < 60) return seconds + " s";
        int m = seconds / 60;
        if (m < 60) return m + " min";
        return m / 60 + " h" + (m % 60 == 0 ? "" : " " + m % 60 + " min");
    }

    /** "4 s ago", "3 min ago", "2 h ago". */
    public static String ago(Instant then, Instant now) {
        if (then == null) return null;
        long s = Math.max(0, Duration.between(then, now).getSeconds());
        if (s < 60) return s + " s ago";
        if (s < 3600) return s / 60 + " min ago";
        return s / 3600 + " h ago";
    }
}
