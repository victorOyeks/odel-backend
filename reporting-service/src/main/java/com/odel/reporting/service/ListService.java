package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.entity.Snapshot.*;
import com.odel.reporting.entity.StudentRow;
import com.odel.reporting.repository.StoreRepository;
import com.odel.reporting.repository.StoreRepository.StudentQuery;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** The lists every number opens: students, centres, courses, programmes, a centre's courses. Paginated, with live search. */
@Service
public class ListService {
    private final StoreRepository store;
    private final AccessService access;
    private final Clock clock;

    public ListService(StoreRepository store, AccessService access, Clock clock) {
        this.store = store;
        this.access = access;
        this.clock = clock;
    }

    public static int size(Integer size) {
        return size == null ? 25 : Math.max(1, Math.min(100, size));
    }

    public static int page(Integer page) {
        return page == null ? 0 : Math.max(0, page);
    }

    static <T> List<T> slice(List<T> all, int page, int size) {
        int from = Math.min(all.size(), page * size);
        return all.subList(from, Math.min(all.size(), from + size));
    }

    static boolean matches(String q, String... values) {
        if (q == null || q.isBlank()) return true;
        String needle = q.trim().toLowerCase(Locale.ROOT);
        for (String v : values) if (v != null && v.toLowerCase(Locale.ROOT).contains(needle)) return true;
        return false;
    }

    Instant computedAt() {
        return store.university().map(StoreRepository.Stored::computedAt).orElse(null);
    }

    String label(Instant at) {
        return Labels.when(at, clock.instant());
    }

    static Boolean bool(String s) {
        if (s == null || s.isBlank()) return null;
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "1" -> true;
            case "false", "no", "0" -> false;
            default -> throw ApiException.badRequest("invalid", "Use true or false.");
        };
    }

    // ------------------------------------------------------------------ students

    /** The students query in the caller's scope (a coordinator: her centres; asking for another centre is refused). */
    public StudentQuery studentQuery(CurrentUser cu, UUID centreId, UUID programmeId, Integer level, String fee, String registered, String active, String inactive,
                                     String q, Collection<UUID> ids, String sort, int page, int size) {
        AccessService.Scope s = access.scope(cu);
        Collection<UUID> centres;
        if (centreId != null) {
            if (!s.sees(centreId)) throw AccessService.notYourCentre(s, centreId);
            centres = List.of(centreId);
        } else {
            centres = s.wide() ? null : s.centreIds();
        }
        Boolean feePaid = fee == null || fee.isBlank() ? null : switch (fee.trim().toUpperCase(Locale.ROOT)) {
            case "PAID" -> true;
            case "NOT_PAID" -> false;
            default -> throw ApiException.badRequest("invalid", "fee is PAID or NOT_PAID.");
        };
        return new StudentQuery(centres, programmeId, level, feePaid, bool(registered), bool(active), bool(inactive), q, ids, sort, page, size);
    }

    public StudentPage students(CurrentUser cu, UUID centreId, UUID programmeId, Integer level, String fee, String registered, String active, String inactive,
                                String q, String sort, Integer page, Integer size) {
        int p = page(page), n = size(size);
        StudentQuery f = studentQuery(cu, centreId, programmeId, level, fee, registered, active, inactive, q, null, sort, p, n);
        StoreRepository.Page res = store.students(f);
        StoreRepository.Counts c = store.counts(f);
        Instant now = clock.instant();
        List<StudentItem> items = res.items().stream().map(r -> student(r, now)).toList();
        String showing = res.total() == 0 ? "No students" : "Showing " + (p * n + 1) + "–" + (p * n + items.size()) + " of " + res.total();
        List<Option> programmes = store.programmes().stream().filter(x -> x.students() > 0).sorted(Comparator.comparing(Programme::name))
                .map(x -> new Option(x.id().toString(), x.name())).toList();
        Instant at = computedAt();
        return new StudentPage(items, p, n, res.total(), showing, new StudentCounts(c.all(), c.inactive(), c.notPaid(), c.notRegistered()),
                new StudentFilters(programmes, store.levels()), res.total() == 0 ? "No students match. Clear a filter or search again." : null, at, label(at));
    }

    static StudentItem student(StudentRow r, Instant now) {
        return new StudentItem(r.studentId(), r.matricNumber(), r.fullName(), r.programmeId() == null ? null : new ProgrammeBrief(r.programmeId(), r.programmeCode(), r.programmeName()),
                r.level(), r.centreId() == null ? null : new Ref(r.centreId(), r.centreName()), r.status(), r.registered(), r.courseCount(), r.totalUnits(),
                r.feePaid() ? "PAID" : "NOT_PAID", r.lastActiveAt(), Labels.lastActive(r.lastActiveAt(), now), r.inactive(), r.daysInactive(), r.attendancePercent());
    }

    // ------------------------------------------------------------------ centres

    public List<Centre> centresFor(CurrentUser cu, String sort, String dir, String status, String q) {
        AccessService.Scope s = access.scope(cu);
        List<Centre> all = store.centres().stream().filter(c -> s.sees(c.id())).filter(c -> matches(q, c.name(), c.code(), c.coordinator() == null ? null : c.coordinator().name()))
                .filter(c -> status == null || status.isBlank() || ("NEEDS_ATTENTION".equalsIgnoreCase(status) ? c.needsAttention() : status.equalsIgnoreCase(c.status())))
                .toList();
        String key = sort == null || sort.isBlank() ? "students" : sort;
        boolean asc = dir != null ? dir.equalsIgnoreCase("asc") : (key.equals("weeklyActive") || key.equals("passRate") || key.equals("name"));
        Function<Centre, Comparable> by = switch (key) {
            case "name" -> c -> c.name().toLowerCase(Locale.ROOT);
            case "feePaid" -> c -> c.feePaidPercent() == null ? -1 : c.feePaidPercent();
            case "weeklyActive" -> c -> c.weeklyActivePercent() == null ? (asc ? 1000 : -1) : c.weeklyActivePercent();
            case "passRate" -> c -> c.passRate() == null ? (asc ? 1000 : -1) : c.passRate();
            case "computers" -> Centre::computers;
            case "inactive" -> Centre::inactive;
            case "students" -> Centre::students;
            default -> throw ApiException.badRequest("invalid", "Sort by students, name, feePaid, weeklyActive, passRate or computers.");
        };
        @SuppressWarnings("unchecked")
        Comparator<Centre> cmp = Comparator.comparing(c -> (Comparable<Object>) by.apply(c));
        if (!asc) cmp = cmp.reversed();
        List<Centre> sorted = new ArrayList<>(all);
        sorted.sort(cmp.thenComparing(Centre::name));
        return sorted;
    }

    public CentrePage centres(CurrentUser cu, String sort, String dir, String status, String q, Integer page, Integer size) {
        int p = page(page), n = size(size);
        List<Centre> sorted = centresFor(cu, sort, dir, status, q);
        AccessService.Scope s = access.scope(cu);
        List<Centre> inScope = store.centres().stream().filter(c -> s.sees(c.id())).toList();
        Instant at = computedAt();
        return new CentrePage(slice(sorted, p, n).stream().map(DashboardService::item).toList(),
                new CentreCounts(inScope.size(), (int) inScope.stream().filter(Centre::needsAttention).count()), p, n, sorted.size(), at, label(at));
    }

    public CentreCoursePage centreCourses(CurrentUser cu, UUID centreId, String q, Integer page, Integer size) {
        access.requireCentre(cu, centreId);
        if (store.centre(centreId).isEmpty()) throw ApiException.notFound();
        int p = page(page), n = size(size);
        List<CentreCourse> rows = new ArrayList<>();
        for (Course c : store.courses()) {
            if (!matches(q, c.code(), c.title(), c.lecturer() == null ? null : c.lecturer().name())) continue;
            for (CourseCentre cc : c.byCentre() == null ? List.<CourseCentre>of() : c.byCentre()) {
                if (centreId.equals(cc.centreId())) rows.add(new CentreCourse(c.id(), c.code(), c.title(), c.lecturer(), c.facilitators(), cc.students(),
                        cc.weeklyActivePercent(), cc.liveAttendancePercent()));
            }
        }
        rows.sort(Comparator.comparing(CentreCourse::code));
        Instant at = computedAt();
        return new CentreCoursePage(slice(rows, p, n), p, n, rows.size(), at, label(at));
    }

    // ------------------------------------------------------------------ courses

    static Predicate<Course> filter(String f) {
        return switch (f == null || f.isBlank() ? "ALL" : f.toUpperCase(Locale.ROOT)) {
            case "ALL" -> c -> true;
            case "CONTENT_THIS_WEEK" -> Course::contentThisWeek;
            case "NO_CONTENT" -> Course::noContent2Weeks;
            case "LIVE_THIS_WEEK" -> Course::liveThisWeek;
            case "NO_LIVE_THIS_WEEK" -> c -> !c.liveThisWeek();
            case "RESULTS_PENDING" -> c -> !"NONE".equals(c.resultsStatus()) && !"PUBLISHED".equals(c.resultsStatus());
            case "NO_LECTURER" -> c -> c.lecturer() == null;
            default -> throw ApiException.badRequest("invalid", "Choose a filter: ALL, CONTENT_THIS_WEEK, NO_CONTENT, LIVE_THIS_WEEK, NO_LIVE_THIS_WEEK, RESULTS_PENDING or NO_LECTURER.");
        };
    }

    public List<Course> coursesFor(CurrentUser cu, String filter, String q) {
        access.requireWide(cu);
        Predicate<Course> f = filter(filter);
        return store.courses().stream().filter(f).filter(c -> matches(q, c.code(), c.title(), c.lecturer() == null ? null : c.lecturer().name()))
                .sorted(Comparator.comparing(Course::code)).toList();
    }

    public CoursePage courses(CurrentUser cu, String filter, String q, Integer page, Integer size) {
        int p = page(page), n = size(size);
        List<Course> list = coursesFor(cu, filter, q);
        List<Course> all = store.courses();
        CourseCounts counts = new CourseCounts(all.size(), count(all, filter("NO_CONTENT")), count(all, filter("NO_LIVE_THIS_WEEK")), count(all, filter("RESULTS_PENDING")),
                count(all, filter("NO_LECTURER")), count(all, filter("CONTENT_THIS_WEEK")), count(all, filter("LIVE_THIS_WEEK")));
        Optional<StoreRepository.Stored> st = store.university();
        String resultsSem = st.map(x -> x.university().results() == null ? null : x.university().results().semesterLabel()).orElse(null);
        Instant at = st.map(StoreRepository.Stored::computedAt).orElse(null);
        return new CoursePage(slice(list, p, n).stream().map(ListService::courseItem).toList(), counts, resultsSem, p, n, list.size(), at, label(at));
    }

    static int count(List<Course> l, Predicate<Course> f) {
        return (int) l.stream().filter(f).count();
    }

    static CourseItem courseItem(Course c) {
        WeekRef last = c.lastContent() == null ? null : new WeekRef(c.lastContent().number(), c.lastContent().opensOn(), Labels.week(c.lastContent().number(), c.lastContent().opensOn()));
        ResultsState rs = c.resultsStatus() == null || "NONE".equals(c.resultsStatus()) ? null : new ResultsState(c.resultsStatus(), c.resultsStep(), Labels.results(c.resultsStatus(), c.resultsStep()));
        return new CourseItem(c.id(), c.code(), c.title(), c.lecturer(), c.hod(), last, c.contentThisWeek(), c.noContent2Weeks(), c.liveHeld(), c.liveWeeks(),
                c.liveHeld() + " of " + c.liveWeeks(), c.liveThisWeek(), c.students(), rs, c.lecturer() == null ? "HOD" : "LECTURER");
    }

    // ------------------------------------------------------------------ programmes

    public List<Programme> programmesFor(CurrentUser cu, String sort, String dir, String q) {
        access.requireWide(cu);
        String key = sort == null || sort.isBlank() ? "students" : sort;
        boolean asc = dir != null ? dir.equalsIgnoreCase("asc") : (key.equals("name") || key.equals("passRate") || key.equals("weeklyActive"));
        Function<Programme, Comparable> by = switch (key) {
            case "name" -> x -> x.name().toLowerCase(Locale.ROOT);
            case "feePaid" -> x -> x.feePaidPercent() == null ? -1 : x.feePaidPercent();
            case "weeklyActive" -> x -> x.weeklyActivePercent() == null ? (asc ? 1000 : -1) : x.weeklyActivePercent();
            case "passRate" -> x -> x.passRate() == null ? (asc ? 1000 : -1) : x.passRate();
            case "students" -> Programme::students;
            default -> throw ApiException.badRequest("invalid", "Sort by students, name, feePaid, weeklyActive or passRate.");
        };
        @SuppressWarnings("unchecked")
        Comparator<Programme> cmp = Comparator.comparing(x -> (Comparable<Object>) by.apply(x));
        if (!asc) cmp = cmp.reversed();
        List<Programme> l = new ArrayList<>(store.programmes().stream().filter(x -> matches(q, x.name(), x.code())).toList());
        l.sort(cmp.thenComparing(Programme::name));
        return l;
    }

    public ProgrammePage programmes(CurrentUser cu, String sort, String dir, String q, Integer page, Integer size) {
        int p = page(page), n = size(size);
        List<Programme> l = programmesFor(cu, sort, dir, q);
        Instant at = computedAt();
        return new ProgrammePage(slice(l, p, n).stream().map(x -> new ProgrammeItem(x.id(), x.code(), x.name(), x.faculty(), x.students(), x.feePaidPercent(),
                x.weeklyActivePercent(), x.passRate())).toList(), p, n, l.size(), at, label(at));
    }
}
