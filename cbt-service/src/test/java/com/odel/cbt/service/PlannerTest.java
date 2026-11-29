package com.odel.cbt.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class PlannerTest {
    @Test
    void capacityCountsOnlyFreeRooms() {
        var rooms = List.of(new Planner.RoomCap(UUID.randomUUID(), "Room 1", "A", 39, null),
                new Planner.RoomCap(UUID.randomUUID(), "Room 2", "B", 30, "CSC 103 · 9:00 am – 10:30 am"));
        assertThat(Planner.capacity(rooms)).isEqualTo(39);
    }

    @Test
    void moreStudentsThanSeatsOverflowInMatricOrder() {
        List<String> byMatric = List.of("0001", "0002", "0003", "0004", "0005");
        var s = Planner.split(byMatric, 3);
        assertThat(s.stay()).containsExactly("0001", "0002", "0003");
        assertThat(s.overflow()).containsExactly("0004", "0005");
        assertThat(Planner.split(byMatric, 10).overflow()).isEmpty();
        assertThat(Planner.split(byMatric, 0).stay()).isEmpty();
    }

    @Test
    void carryOverClashesAreStudentsInBothSlots() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        Map<String, Collection<UUID>> others = new LinkedHashMap<>();
        others.put("CSC 103", List.of(b, UUID.randomUUID()));
        others.put("MTH 202", List.of(c));
        var clashes = Planner.clashes(List.of(a, b, c), others);
        assertThat(clashes).containsOnlyKeys(b, c);
        assertThat(clashes.get(b)).isEqualTo("CSC 103");
    }

    @Test
    void overlapsDoNotCountTouchingEnds() {
        Instant s = Instant.parse("2027-04-12T08:00:00Z");
        assertThat(Planner.overlaps(s, s.plusSeconds(5400), s.plusSeconds(5400), s.plusSeconds(9000))).isFalse();
        assertThat(Planner.overlaps(s, s.plusSeconds(5400), s.plusSeconds(3600), s.plusSeconds(9000))).isTrue();
    }

    @Test
    void secondSlotSuggestionSameDayOrNextWorkingDay() {
        // Mon 12 Apr 2027 9:00 am, 90 min → 11:00 am the same day
        Instant nine = Labels.at(java.time.LocalDate.of(2027, 4, 12), java.time.LocalTime.of(9, 0));
        assertThat(Labels.at(Planner.suggestion(nine, 90))).isEqualTo("Mon 12 Apr · 11:00 am");
        // 4:00 pm, 120 min → would end after 6 pm: next day 9:00 am
        Instant four = Labels.at(java.time.LocalDate.of(2027, 4, 12), java.time.LocalTime.of(16, 0));
        assertThat(Labels.at(Planner.suggestion(four, 120))).isEqualTo("Tue 13 Apr · 9:00 am");
        // Saturday afternoon → Monday
        Instant sat = Labels.at(java.time.LocalDate.of(2027, 4, 17), java.time.LocalTime.of(16, 0));
        assertThat(Labels.at(Planner.suggestion(sat, 120))).isEqualTo("Mon 19 Apr · 9:00 am");
    }
}
