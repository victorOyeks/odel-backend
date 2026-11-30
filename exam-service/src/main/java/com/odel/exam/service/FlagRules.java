package com.odel.exam.service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The automatic flags on an online sitting, worked out when it is submitted. Face checks are out of scope; these rules use only what the
 * browser reports: no photo for longer than the allowed gap, more tab switches than allowed, the exam opened on another device, and a
 * sitting submitted because the warnings ran out.
 */
public final class FlagRules {
    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private FlagRules() {}

    /** One flag: a code for the screen and a sentence for people. */
    public record Flag(String code, String label) {}

    /** What the rules look at. snapshotTimes in any order; endedAt = when the sitting was submitted. */
    public record Sitting(
            Instant startedAt,
            Instant endedAt,
            List<Instant> snapshotTimes,
            int tabSwitches,
            int otherDevices,
            boolean submittedAfterWarnings,
            int warnings) {}

    /** The exam's rules (PR-03). */
    public record Rules(int snapshotGapMinutes, int allowedTabSwitches) {}

    /** Every flag that applies to the sitting, in a fixed order. */
    public static List<Flag> flags(Sitting sitting, Rules rules) {
        List<Flag> flags = new ArrayList<>();
        Flag gap = longestGap(sitting, rules.snapshotGapMinutes());
        if (gap != null) {
            flags.add(gap);
        }
        if (sitting.tabSwitches() > rules.allowedTabSwitches()) {
            flags.add(new Flag("TAB_SWITCHES", "Left the exam " + times(sitting.tabSwitches()) + " (" + rules.allowedTabSwitches() + " allowed)"));
        }
        if (sitting.otherDevices() > 0) {
            flags.add(new Flag("OTHER_DEVICE", "Tried to open the exam on another device"));
        }
        if (sitting.submittedAfterWarnings()) {
            flags.add(new Flag("WARNINGS", "Submitted after " + sitting.warnings() + " warnings"));
        }
        return flags;
    }

    /**
     * The longest stretch with no photo, counting from the start to the first photo and from the last photo to the end; a flag when it is
     * longer than the allowed gap. Photos outside the sitting are ignored.
     */
    static Flag longestGap(Sitting sitting, int gapMinutes) {
        if (sitting.startedAt() == null || sitting.endedAt() == null) {
            return null;
        }
        List<Instant> times = new ArrayList<>();
        for (Instant time : sitting.snapshotTimes()) {
            boolean inside = !time.isBefore(sitting.startedAt()) && !time.isAfter(sitting.endedAt());
            if (inside) {
                times.add(time);
            }
        }
        times.sort(null);
        Instant gapStart = sitting.startedAt();
        Instant longestStart = null;
        Instant longestEnd = null;
        Duration longest = Duration.ZERO;
        times.add(sitting.endedAt());
        for (Instant time : times) {
            Duration gap = Duration.between(gapStart, time);
            if (gap.compareTo(longest) > 0) {
                longest = gap;
                longestStart = gapStart;
                longestEnd = time;
            }
            gapStart = time;
        }
        if (longest.compareTo(Duration.ofMinutes(gapMinutes)) <= 0) {
            return null;
        }
        long minutes = longest.toMinutes();
        String label = "No photo for " + minutes + " minutes (" + time(longestStart) + " – " + time(longestEnd) + ")";
        return new Flag("NO_SNAPSHOT", label);
    }

    static String times(int count) {
        if (count == 1) {
            return "once";
        }
        if (count == 2) {
            return "twice";
        }
        return count + " times";
    }

    static String time(Instant at) {
        return TIME.format(at.atZone(LAGOS)).toLowerCase(Locale.ROOT);
    }
}
