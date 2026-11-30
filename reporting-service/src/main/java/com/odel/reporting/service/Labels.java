package com.odel.reporting.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels, Africa/Lagos: "Today · 6:00 am", "Yesterday · 9:14 pm", "Mon 9 Feb · 6:00 am", "Week 3 · 25 Jan". */
public final class Labels {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter WEEKDAY_TIME = DateTimeFormatter.ofPattern("h:mm a EEE", Locale.ENGLISH);

    private Labels() {}

    public static String when(Instant at, Instant now) {
        if (at == null) return null;
        ZonedDateTime z = at.atZone(Aggregator.LAGOS);
        LocalDate today = LocalDate.ofInstant(now, Aggregator.LAGOS);
        String time = z.format(TIME).toLowerCase(Locale.ROOT);
        if (z.toLocalDate().equals(today)) return "Today · " + time;
        if (z.toLocalDate().equals(today.minusDays(1))) return "Yesterday · " + time;
        return z.format(DAY) + " · " + time;
    }

    public static String lastActive(Instant at, Instant now) {
        return at == null ? "Never" : when(at, now);
    }

    /** "6:00 pm Thu" (CD-01's this-week rows). */
    public static String classTime(Instant at) {
        String s = at.atZone(Aggregator.LAGOS).format(WEEKDAY_TIME);
        int i = s.lastIndexOf(' ');
        return s.substring(0, i).toLowerCase(Locale.ROOT) + s.substring(i);
    }

    public static String week(int number, LocalDate opensOn) {
        return "Week " + number + (opensOn == null ? "" : " · " + opensOn.format(SHORT));
    }

    public static String change(Integer change, String unit, String what) {
        if (change == null) return null;
        String sign = change > 0 ? "+" : change < 0 ? "-" : "±";
        return sign + Math.abs(change) + unit + " on " + what;
    }

    public static String status(String status) {
        return switch (status == null ? "" : status) {
            case "HEALTHY" -> "Healthy";
            case "LOW_ACTIVITY" -> "Low activity";
            case "NEEDS_A_CALL" -> "Needs a call";
            default -> "No data yet";
        };
    }

    public static String results(String status, String step) {
        return switch (status == null ? "NONE" : status) {
            case "DRAFT" -> "With the lecturer";
            case "RETURNED" -> "Returned to the lecturer";
            case "SUBMITTED" -> switch (step == null ? "" : step) {
                case "HOD" -> "With the HOD";
                case "FACULTY_BOARD" -> "With the faculty board";
                case "DIRECTOR" -> "With the ODeL director";
                case "SENATE" -> "With Senate";
                default -> "In the approval chain";
            };
            case "APPROVED" -> "Approved, not yet published";
            case "PUBLISHED" -> "Published";
            default -> "No results yet";
        };
    }
}
