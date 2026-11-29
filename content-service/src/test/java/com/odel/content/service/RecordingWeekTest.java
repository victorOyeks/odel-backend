package com.odel.content.service;

import com.odel.content.entity.Week;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RecordingWeekTest {
    static Week week(int n, LocalDate opens) {
        Week w = new Week();
        w.setId(UUID.randomUUID());
        w.setNumber(n);
        w.setOpensOn(opens);
        return w;
    }

    @Test
    void aClassRecordingGoesToTheWeekItHappenedIn() {
        LocalDate mon = LocalDate.of(2027, 2, 8);
        List<Week> weeks = List.of(week(4, mon.minusWeeks(1)), week(5, mon), week(6, mon.plusWeeks(1)), week(7, null));
        assertThat(RecordingService.weekFor(weeks, LocalDate.of(2027, 2, 11)).getNumber()).isEqualTo(5);
        assertThat(RecordingService.weekFor(weeks, mon.plusWeeks(1)).getNumber()).isEqualTo(6);
        assertThat(RecordingService.weekFor(weeks, mon.minusWeeks(3)).getNumber()).as("before every week: week 1 of the list").isEqualTo(4);
        assertThat(RecordingService.weekFor(List.of(), mon)).isNull();
    }
}
