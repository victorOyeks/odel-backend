package com.odel.content.service;

import com.odel.content.entity.Item;
import com.odel.content.entity.Offering;
import com.odel.content.entity.Week;
import com.odel.content.repository.ItemRepository;
import com.odel.content.repository.OfferingRepository;
import com.odel.content.repository.ProgressRepository;
import com.odel.content.repository.WeekRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** reporting-service's content feed: activity per student per course, and items a student can open per week (hidden, failed and preparing left out). */
class ReportingFeedTest {
    final ProgressRepository progress = mock(ProgressRepository.class);
    final OfferingRepository offerings = mock(OfferingRepository.class);
    final WeekRepository weeks = mock(WeekRepository.class);
    final ItemRepository items = mock(ItemRepository.class);
    final ReportingFeed feed = new ReportingFeed(progress, offerings, weeks, items);

    static Item item(UUID offering, UUID week, Item.Status status, boolean hidden) {
        Item i = new Item();
        i.setId(UUID.randomUUID());
        i.setOfferingId(offering);
        i.setWeekId(week);
        i.setStatus(status);
        i.setHidden(hidden);
        return i;
    }

    static Week week(UUID offering, int n, LocalDate opens, boolean hidden) {
        Week w = new Week();
        w.setId(UUID.randomUUID());
        w.setOfferingId(offering);
        w.setNumber(n);
        w.setTitle("Week " + n);
        w.setOpensOn(opens);
        w.setHidden(hidden);
        return w;
    }

    @Test
    void readinessCountsOnlyWhatStudentsCanOpen() {
        UUID sem = UUID.randomUUID(), course = UUID.randomUUID();
        Offering o = new Offering();
        o.setId(UUID.randomUUID());
        o.setCourseId(course);
        o.setSemesterId(sem);
        Week w1 = week(o.getId(), 1, LocalDate.parse("2027-01-04"), false), w2 = week(o.getId(), 2, LocalDate.parse("2027-01-11"), false),
                w3 = week(o.getId(), 3, LocalDate.parse("2027-01-18"), true);
        when(offerings.forSemester(sem)).thenReturn(List.of(o));
        when(weeks.forOfferings(any())).thenReturn(List.of(w2, w1, w3));
        when(items.forOfferings(any())).thenReturn(List.of(item(o.getId(), w1.getId(), Item.Status.READY, false),
                item(o.getId(), w1.getId(), Item.Status.KEPT_ORIGINAL, false), item(o.getId(), w1.getId(), Item.Status.READY, true),
                item(o.getId(), w2.getId(), Item.Status.PROCESSING, false), item(o.getId(), w2.getId(), Item.Status.FAILED, false)));
        var r = feed.readiness(sem);
        assertThat(r.items()).hasSize(1);
        assertThat(r.items().get(0).courseId()).isEqualTo(course);
        assertThat(r.items().get(0).weeks()).extracting(ReportingFeed.WeekReadiness::number).containsExactly(1, 2);
        assertThat(r.items().get(0).weeks()).extracting(ReportingFeed.WeekReadiness::items).containsExactly(2, 0);
    }

    @Test
    void noOfferingsNoRows() {
        when(offerings.forSemester(any())).thenReturn(List.of());
        assertThat(feed.readiness(UUID.randomUUID()).items()).isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void activityPerStudentAndCourse() {
        UUID st = UUID.randomUUID(), c = UUID.randomUUID();
        Instant at = Instant.parse("2027-02-08T10:00:00Z");
        when(progress.latestPerStudentCourse(any())).thenReturn(List.of(new Object[]{st, c, at}, new Object[]{UUID.randomUUID(), c, null}));
        var a = feed.activity(UUID.randomUUID());
        assertThat(a.items()).containsExactly(new ReportingFeed.Activity(st, c, at));
    }
}
