package com.odel.results.service;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Mon 28 Jun", "28 Jun", "Mon 28 Jun · 8:00 am"; scores "24", "17.5"; GPAs "3.28". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.UK);
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    public static String shortDay(Instant t) {
        return t == null ? null : SHORT.format(t.atZone(LAGOS));
    }

    public static String longDay(Instant t) {
        return t == null ? null : LONG.format(t.atZone(LAGOS));
    }

    public static String at(Instant t) {
        if (t == null) return null;
        ZonedDateTime z = t.atZone(LAGOS);
        return DAY.format(z) + " · " + TIME.format(z).toLowerCase(Locale.UK);
    }

    /** "2 days", "5 hours", "Today". */
    public static String waiting(Instant since, Instant now) {
        if (since == null) return null;
        long hours = Duration.between(since, now).toHours();
        if (hours < 1) return "Just now";
        if (hours < 24) return hours + (hours == 1 ? " hour" : " hours");
        long days = hours / 24;
        return days + (days == 1 ? " day" : " days");
    }

    public static String score(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    public static String gpa(BigDecimal v) {
        return v == null ? null : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    public static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** "With the HOD" → "with the HOD" (keeps HOD, ODeL). */
    public static String lowerFirst(String s) {
        return s == null || s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    public static String semesterOrdinal(int n) {
        return n == 1 ? "1st" : n == 2 ? "2nd" : n == 3 ? "3rd" : n + "th";
    }
}
