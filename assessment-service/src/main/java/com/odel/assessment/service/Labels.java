package com.odel.assessment.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Plain-English labels in Lagos time: "Mon 22 Feb · 11:59 pm", "Mon 22 Feb"; marks "7.5". */
public final class Labels {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.UK);

    private Labels() {}

    /** "Mon 22 Feb · 11:59 pm". */
    public static String at(Instant instant) {
        if (instant == null) {
            return null;
        }
        ZonedDateTime local = instant.atZone(LAGOS);
        return DAY.format(local) + " · " + TIME.format(local).toLowerCase(Locale.UK);
    }

    /** "Mon 22 Feb". */
    public static String day(Instant instant) {
        if (instant == null) {
            return null;
        }
        return DAY.format(instant.atZone(LAGOS));
    }

    public static String day(LocalDate date) {
        if (date == null) {
            return null;
        }
        return DAY.format(date);
    }

    /** 7.50 → "7.5", 8.00 → "8". */
    public static String mark(BigDecimal value) {
        if (value == null) {
            return null;
        }
        return value.stripTrailingZeros().toPlainString();
    }

    public static String plural(long count, String one, String many) {
        if (count == 1) {
            return count + " " + one;
        }
        return count + " " + many;
    }
}
