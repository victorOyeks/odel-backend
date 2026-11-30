package com.odel.content.service;

import com.odel.content.entity.Item;
import com.odel.content.entity.Offering;
import com.odel.content.entity.Week;
import com.odel.content.repository.ItemRepository;
import com.odel.content.repository.OfferingRepository;
import com.odel.content.repository.ProgressRepository;
import com.odel.content.repository.WeekRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * reporting-service (B7), read only: each student's latest content activity per course, and each course's weeks with how many items a
 * student can open (course readiness). Both for one semester; every query is filtered to the university in context.
 */
@Service
public class ReportingFeed {
    private final ProgressRepository progress;
    private final OfferingRepository offerings;
    private final WeekRepository weeks;
    private final ItemRepository items;

    public ReportingFeed(ProgressRepository progress, OfferingRepository offerings, WeekRepository weeks, ItemRepository items) {
        this.progress = progress;
        this.offerings = offerings;
        this.weeks = weeks;
        this.items = items;
    }

    public record Activity(UUID studentId, UUID courseId, Instant lastSeenAt) {}

    public record Activities(List<Activity> items) {}

    public record WeekReadiness(int number, String title, LocalDate opensOn, int items) {}

    public record CourseReadiness(UUID courseId, UUID offeringId, List<WeekReadiness> weeks) {}

    public record Readiness(List<CourseReadiness> items) {}

    @Transactional(readOnly = true)
    public Activities activity(UUID semesterId) {
        List<Activity> out = new ArrayList<>();
        for (Object[] r : progress.latestPerStudentCourse(semesterId)) {
            if (r[0] == null || r[2] == null) continue;
            out.add(new Activity((UUID) r[0], (UUID) r[1], (Instant) r[2]));
        }
        return new Activities(out);
    }

    @Transactional(readOnly = true)
    public Readiness readiness(UUID semesterId) {
        List<Offering> os = offerings.forSemester(semesterId);
        if (os.isEmpty()) return new Readiness(List.of());
        List<UUID> ids = os.stream().map(Offering::getId).toList();
        Map<UUID, List<Week>> ws = weeks.forOfferings(ids).stream().collect(Collectors.groupingBy(Week::getOfferingId));
        Map<UUID, Long> perWeek = items.forOfferings(ids).stream().filter(ReportingFeed::opensForStudents)
                .filter(i -> i.getWeekId() != null).collect(Collectors.groupingBy(Item::getWeekId, Collectors.counting()));
        return new Readiness(os.stream().map(o -> new CourseReadiness(o.getCourseId(), o.getId(),
                ws.getOrDefault(o.getId(), List.of()).stream().filter(w -> !w.isHidden()).sorted(Comparator.comparingInt(Week::getNumber))
                        .map(w -> new WeekReadiness(w.getNumber(), w.getTitle(), w.getOpensOn(), perWeek.getOrDefault(w.getId(), 0L).intValue())).toList()))
                .toList());
    }

    /** What a registered student could open: not hidden, ready (or kept as the original file), not a replacement still uploading. */
    static boolean opensForStudents(Item i) {
        return !i.isHidden() && i.usable() && i.getReplacesItemId() == null;
    }
}
