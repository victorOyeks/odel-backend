package com.odel.exam.service;

import com.odel.exam.service.FlagRules.Flag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The automatic flags on an online sitting: no photo for too long, too many tab switches, another device, the last warning. */
class FlagRulesTest {
    // Tue 13 Apr 2027, 1:00 pm in Lagos (12:00 UTC).
    final Instant start = Instant.parse("2027-04-13T12:00:00Z");
    final Instant end = start.plusSeconds(60 * 60);
    final FlagRules.Rules rules = new FlagRules.Rules(2, 1);

    List<Instant> everyThirtySeconds(Instant from, Instant to) {
        List<Instant> times = new ArrayList<>();
        for (Instant time = from; !time.isAfter(to); time = time.plusSeconds(30)) {
            times.add(time);
        }
        return times;
    }

    @Test
    void aCleanSittingHasNoFlags() {
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, end, everyThirtySeconds(start.plusSeconds(10), end), 1, 0, false, 1);
        assertThat(FlagRules.flags(sitting, rules)).isEmpty();
    }

    @Test
    void sixMinutesWithoutAPhotoIsFlaggedWithTheTimes() {
        List<Instant> times = everyThirtySeconds(start, start.plusSeconds(22 * 60));
        times.addAll(everyThirtySeconds(start.plusSeconds(28 * 60), end));
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, end, times, 0, 0, false, 0);
        List<Flag> flags = FlagRules.flags(sitting, rules);
        assertThat(flags).extracting(Flag::code).containsExactly("NO_SNAPSHOT");
        assertThat(flags.get(0).label()).isEqualTo("No photo for 6 minutes (1:22 pm – 1:28 pm)");
    }

    @Test
    void noPhotoAtAllCountsFromTheStartToTheEnd() {
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, start.plusSeconds(5 * 60), List.of(), 0, 0, false, 0);
        assertThat(FlagRules.flags(sitting, rules).get(0).label()).isEqualTo("No photo for 5 minutes (1:00 pm – 1:05 pm)");
    }

    @Test
    void aGapOfExactlyTheAllowedMinutesIsNotFlagged() {
        List<Instant> times = List.of(start.plusSeconds(120), start.plusSeconds(240));
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, start.plusSeconds(360), times, 0, 0, false, 0);
        assertThat(FlagRules.flags(sitting, rules)).isEmpty();
    }

    @Test
    void photosOutsideTheSittingAreIgnored() {
        List<Instant> times = new ArrayList<>(List.of(start.minusSeconds(600), end.plusSeconds(600)));
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, start.plusSeconds(180), times, 0, 0, false, 0);
        assertThat(FlagRules.flags(sitting, rules)).extracting(Flag::code).containsExactly("NO_SNAPSHOT");
    }

    @Test
    void moreTabSwitchesThanAllowedIsFlagged() {
        FlagRules.Sitting twice = new FlagRules.Sitting(start, end, everyThirtySeconds(start, end), 2, 0, false, 2);
        List<Flag> flags = FlagRules.flags(twice, rules);
        assertThat(flags).extracting(Flag::code).containsExactly("TAB_SWITCHES");
        assertThat(flags.get(0).label()).isEqualTo("Left the exam twice (1 allowed)");
        FlagRules.Sitting once = new FlagRules.Sitting(start, end, everyThirtySeconds(start, end), 1, 0, false, 1);
        assertThat(FlagRules.flags(once, rules)).isEmpty();
    }

    @Test
    void anotherDeviceAndTheLastWarningAreFlagged() {
        FlagRules.Sitting sitting = new FlagRules.Sitting(start, end, everyThirtySeconds(start, end), 3, 1, true, 3);
        assertThat(FlagRules.flags(sitting, rules)).extracting(Flag::code).containsExactly("TAB_SWITCHES", "OTHER_DEVICE", "WARNINGS");
        assertThat(FlagRules.flags(sitting, rules).get(0).label()).isEqualTo("Left the exam 3 times (1 allowed)");
        assertThat(FlagRules.flags(sitting, rules).get(2).label()).isEqualTo("Submitted after 3 warnings");
    }
}
