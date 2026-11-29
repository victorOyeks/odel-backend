package com.odel.live.service;

import com.odel.live.service.Clashes.Busy;
import com.odel.live.service.Clashes.Kind;
import com.odel.live.service.Clashes.Wanted;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClashesTest {
    static Instant at(LocalDate d, int h, int m) {
        return Schedule.start(d, LocalTime.of(h, m));
    }

    final LocalDate thu = LocalDate.of(2027, 2, 11), nextThu = thu.plusWeeks(1);

    @Test
    void overlapsButNotTouching() {
        assertThat(Clashes.overlaps(at(thu, 18, 0), at(thu, 19, 0), at(thu, 18, 30), at(thu, 19, 30))).isTrue();
        assertThat(Clashes.overlaps(at(thu, 18, 0), at(thu, 19, 0), at(thu, 19, 0), at(thu, 20, 0))).as("back to back").isFalse();
        assertThat(Clashes.overlaps(at(thu, 18, 0), at(thu, 19, 0), at(thu, 17, 0), at(thu, 18, 0))).isFalse();
    }

    @Test
    void eachClashingDateIsNamedOnce() {
        List<Wanted> w = List.of(new Wanted(at(thu, 18, 0), at(thu, 19, 0)), new Wanted(at(nextThu, 18, 0), at(nextThu, 19, 0)));
        List<Busy> busy = List.of(new Busy(at(nextThu, 17, 30), at(nextThu, 18, 30), "your CSC 305 · Graph algorithms class", Kind.OWN_CLASS),
                new Busy(at(nextThu, 18, 0), at(nextThu, 18, 45), "\"Faculty board\" in your Google Calendar", Kind.CALENDAR));
        var c = Clashes.find(w, busy);
        assertThat(c).hasSize(1);
        assertThat(c.get(0).date()).isEqualTo(nextThu);
        assertThat(c.get(0).label()).isEqualTo("Thu 18 Feb · 6:00 pm");
        assertThat(c.get(0).with()).contains("CSC 305");
        assertThat(c.get(0).kind()).isEqualTo(Kind.OWN_CLASS);
    }

    @Test
    void suggestsTheNearestTimeFreeOnEveryDate() {
        List<Busy> busy = List.of(new Busy(at(thu, 17, 0), at(thu, 18, 30), "x", Kind.OWN_CLASS),
                new Busy(at(nextThu, 18, 30), at(nextThu, 19, 15), "y", Kind.CALENDAR));
        // 18:30 clashes on the 18th, 17:30 on the 11th, 19:00 on the 18th; 19:30 is free on both.
        assertThat(Clashes.suggest(List.of(thu, nextThu), LocalTime.of(18, 0), 60, busy)).contains(LocalTime.of(19, 30));
        assertThat(Clashes.suggest(List.of(thu), LocalTime.of(18, 0), 60, List.of(new Busy(at(thu, 8, 0), at(thu, 21, 0), "all day", Kind.CALENDAR)))).isEmpty();
    }
}
