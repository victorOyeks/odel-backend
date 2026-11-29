package com.odel.live.service;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/** The dates and times of a series, in Lagos time (no daylight saving there, but the zone is used all the same). */
public final class Schedule {
    public static final int MAX_CLASSES = 30;
    public static final int MIN_MINUTES = 15, MAX_MINUTES = 240;

    private Schedule() {}

    /** The first date, then every 7 days up to and including until (one date when not weekly). */
    public static List<LocalDate> dates(LocalDate first, boolean weekly, LocalDate until) {
        List<LocalDate> out = new ArrayList<>();
        out.add(first);
        if (!weekly || until == null) return out;
        for (LocalDate d = first.plusWeeks(1); !d.isAfter(until) && out.size() <= MAX_CLASSES; d = d.plusWeeks(1)) out.add(d);
        return out;
    }

    public static Instant start(LocalDate d, LocalTime t) {
        return ZonedDateTime.of(d, t, Labels.LAGOS).toInstant();
    }

    /** The same Monday-to-Sunday week as d, on the given day (moving "this and later" classes to another weekday). */
    public static LocalDate sameWeek(LocalDate d, DayOfWeek day) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays(day.getValue() - 1L);
    }

    /** RFC 5545 rule for Google Calendar: weekly, n times. */
    public static String rrule(int count) {
        return "RRULE:FREQ=WEEKLY;COUNT=" + count;
    }
}
