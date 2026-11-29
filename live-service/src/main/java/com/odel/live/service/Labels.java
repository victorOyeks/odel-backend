package com.odel.live.service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Thu 11 Feb", "6:00 pm", "Thu 11 Feb · 6:00–7:00 pm", "8 Apr · 9 classes". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    public static String day(LocalDate d) {
        return d == null ? null : DAY.format(d);
    }

    public static String shortDay(LocalDate d) {
        return d == null ? null : SHORT.format(d);
    }

    public static String time(LocalTime t) {
        return t == null ? null : TIME.format(t).toLowerCase(Locale.UK);
    }

    public static String time(Instant t) {
        return t == null ? null : time(t.atZone(LAGOS).toLocalTime());
    }

    public static LocalDate date(Instant t) {
        return t.atZone(LAGOS).toLocalDate();
    }

    /** "Thu 11 Feb · 6:00 pm". */
    public static String at(Instant t) {
        if (t == null) return null;
        ZonedDateTime z = t.atZone(LAGOS);
        return DAY.format(z) + " · " + time(z.toLocalTime());
    }

    /** "Thu 11 Feb · 6:00–7:00 pm" (the am/pm once when both are the same half of the day). */
    public static String when(Instant start, Instant end) {
        ZonedDateTime s = start.atZone(LAGOS), e = end.atZone(LAGOS);
        String a = time(s.toLocalTime()), b = time(e.toLocalTime());
        String range = a.substring(a.length() - 2).equals(b.substring(b.length() - 2)) && s.toLocalDate().equals(e.toLocalDate())
                ? a.substring(0, a.length() - 3) + "–" + b : a + "–" + b;
        return DAY.format(s) + " · " + range;
    }

    /** "8 Apr · 9 classes", "11 Feb · 1 class". */
    public static String until(LocalDate last, int count) {
        return SHORT.format(last) + " · " + count + (count == 1 ? " class" : " classes");
    }

    /** "8 – 14 Feb", "29 Mar – 4 Apr". */
    public static String range(LocalDate from, LocalDate to) {
        if (from.getMonth() == to.getMonth()) return from.getDayOfMonth() + " – " + SHORT.format(to);
        return SHORT.format(from) + " – " + SHORT.format(to);
    }

    /** "45 min", "1 h 2 min". */
    public static String minutes(int m) {
        if (m < 60) return m + " min";
        return m / 60 + " h" + (m % 60 == 0 ? "" : " " + m % 60 + " min");
    }

    public static String size(Long bytes) {
        if (bytes == null) return null;
        double mb = bytes / 1024.0 / 1024.0;
        if (mb < 1) return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
        if (mb < 10) return String.format(Locale.UK, "%.1f MB", mb);
        return Math.round(mb) + " MB";
    }

    /** "in 8 min", "in 2 h", "in 3 days". */
    public static String in(Duration d) {
        long m = Math.max(0, d.toMinutes());
        if (m < 60) return m + " min";
        if (m < 48 * 60) return (m / 60) + " h";
        return (m / 1440) + " days";
    }
}
