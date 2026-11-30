package com.odel.exam.service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Fri 23 Apr", "8:30 am", "Mon 12 Apr · 8:30 am", "1 hr 30 min". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    public static LocalDate today(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), LAGOS);
    }

    public static String day(LocalDate d) {
        return d == null ? null : DAY.format(d);
    }

    public static String shortDay(LocalDate d) {
        return d == null ? null : SHORT.format(d);
    }

    public static String shortDay(Instant t) {
        return t == null ? null : SHORT.format(t.atZone(LAGOS));
    }

    public static String at(Instant t) {
        if (t == null) return null;
        ZonedDateTime z = t.atZone(LAGOS);
        return DAY.format(z) + " · " + TIME.format(z).toLowerCase(Locale.UK);
    }

    /** "Tue 13 Apr · 1:00 pm – 2:00 pm" (an online exam's window); null when either end is missing. */
    public static String window(Instant opens, Instant closes) {
        if (opens == null || closes == null) {
            return null;
        }
        String closing = TIME.format(closes.atZone(LAGOS)).toLowerCase(Locale.UK);
        return at(opens) + " – " + closing;
    }

    /** 90 → "1 hr 30 min", 120 → "2 hours", 45 → "45 min", 60 → "1 hour". */
    public static String duration(int minutes) {
        int h = minutes / 60, m = minutes % 60;
        if (h == 0) return m + " min";
        if (m == 0) return h == 1 ? "1 hour" : h + " hours";
        return h + " hr " + m + " min";
    }

    /** 14.0 → "14", 9.5 → "9.5". */
    public static String marks(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(Math.round(v * 100) / 100.0);
    }

    public static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
