package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.PeerDtos.SemesterItem;
import com.odel.reporting.dto.PeerDtos.Semesters;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.entity.Snapshot.*;
import com.odel.reporting.repository.StoreRepository;
import com.odel.reporting.repository.StoreRepository.Point;
import com.odel.reporting.repository.StoreRepository.Stored;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The dashboards, read from the store only (no other service is asked while a page loads, apart from the coordinator scope): CD-01,
 * DR-01, DR-02, DR-03b, MG-01, MG-05. Every number carries the list it opens.
 */
@Service
public class DashboardService {
    private final StoreRepository store;
    private final AccessService access;
    private final PeerClient peers;
    private final Clock clock;

    public DashboardService(StoreRepository store, AccessService access, PeerClient peers, Clock clock) {
        this.store = store;
        this.access = access;
        this.peers = peers;
        this.clock = clock;
    }

    static Map<String, String> q(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) if (kv[i + 1] != null) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static Open open(String list, String... kv) {
        return new Open(list, q(kv));
    }

    static SemesterView sem(University u) {
        SemesterInfo s = u == null ? null : u.semester();
        return s == null ? null : new SemesterView(s.id(), s.label(), s.week(), s.startsOn(), s.endsOn());
    }

    String label(Instant at) {
        return Labels.when(at, clock.instant());
    }

    /** The semester before the current one (for "on last semester"), and the same semester of the previous session (for "on last session"). */
    Optional<SemesterItem> previous(SemesterInfo cur, boolean sameNumberLastSession) {
        if (cur == null) return Optional.empty();
        Semesters all;
        try {
            all = peers.semestersCached();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (all == null || all.items() == null) return Optional.empty();
        List<SemesterItem> sorted = all.items().stream().filter(s -> s.startsOn() != null)
                .sorted(Comparator.comparing(SemesterItem::startsOn)).toList();
        List<SemesterItem> before = sorted.stream().filter(s -> cur.startsOn() != null && s.startsOn().isBefore(cur.startsOn())).toList();
        if (before.isEmpty()) return Optional.empty();
        if (sameNumberLastSession) {
            Optional<SemesterItem> same = before.stream().filter(s -> s.number() == cur.number() && !Objects.equals(s.sessionId(), cur.sessionId()))
                    .reduce((a, b) -> b);
            if (same.isPresent()) return same;
        }
        return Optional.of(before.get(before.size() - 1));
    }

    Integer weekChange(UUID semesterId, UUID scope, int week) {
        List<Point> ps = store.weekly(semesterId, scope);
        Integer now = null, before = null;
        for (Point p : ps) {
            if (p.week() == week) now = p.percent();
            if (p.week() == week - 1) before = p.percent();
        }
        return now == null || before == null ? null : now - before;
    }

    static Trend trend(List<Point> ps, SemesterInfo s) {
        Integer weeks = s == null || s.startsOn() == null || s.endsOn() == null ? null
                : (int) Math.max(1, Math.ceil((ChronoUnit.DAYS.between(s.startsOn(), s.endsOn()) + 1) / 7.0));
        return new Trend(ps.stream().map(p -> new TrendPoint(p.week(), p.percent())).toList(), weeks);
    }

    // ------------------------------------------------------------------ CD-01

    public CentreList myCentres(CurrentUser cu) {
        AccessService.Scope s = access.scope(cu);
        if (s.wide()) return new CentreList(store.centres().stream().sorted(Comparator.comparing(Centre::name))
                .map(c -> new CentreBrief(c.id(), c.code(), c.name())).toList());
        return new CentreList(s.mine().stream().map(m -> new CentreBrief(m.centreId(), m.centreCode(), m.centreName())).toList());
    }

    public CoordinatorDashboard coordinator(CurrentUser cu, UUID centreId) {
        AccessService.Scope s = access.scope(cu);
        if (centreId == null) {
            if (s.wide()) throw ApiException.badRequest("invalid", "Choose a centre.");
            centreId = s.mine().get(0).centreId();
        }
        if (!s.sees(centreId)) throw AccessService.notYourCentre(s, centreId);
        final UUID cid = centreId;
        Optional<Stored> st = store.university();
        Optional<Centre> row = store.centre(cid);
        CentreBrief brief = row.map(c -> new CentreBrief(c.id(), c.code(), c.name()))
                .orElseGet(() -> s.mine().stream().filter(m -> m.centreId().equals(cid)).findFirst()
                        .map(m -> new CentreBrief(m.centreId(), m.centreCode(), m.centreName())).orElse(null));
        if (brief == null) throw ApiException.notFound();
        University u = st.map(Stored::university).orElse(null);
        Centre c = row.orElse(null);
        if (u == null || c == null) {
            return new CoordinatorDashboard(brief, sem(u), "NO_DATA", Map.of(), null, List.of(),
                    u == null ? null : new CentreNewSession(0, u.semester() == null ? null : u.semester().registrationOpensOn(),
                            u.semester() == null ? null : u.semester().registrationClosesOn(), 0, 0),
                    st.map(Stored::computedAt).orElse(null), st.map(x -> label(x.computedAt())).orElse(null));
        }
        String id = cid.toString();
        Integer change = previous(u.semester(), false).flatMap(p -> store.totals(p.id(), cid)).map(t -> c.students() - t.students()).orElse(null);
        Integer activeChange = u.semester() == null ? null : weekChange(u.semester().id(), cid, u.semester().week());
        Map<String, Stat> cards = new LinkedHashMap<>();
        cards.put("students", new Stat(c.students(), null, change, Labels.change(change, "", "last semester"), null, null, null, null, null, null, null, null, null, null,
                open("students", "centreId", id), null));
        cards.put("feePaid", new Stat(c.feePaid(), c.feePaidPercent(), null, null, c.students() - c.feePaid(), (c.students() - c.feePaid()) + " not paid", null, null, null,
                null, null, null, null, null, open("students", "centreId", id, "fee", "PAID"), open("students", "centreId", id, "fee", "NOT_PAID")));
        cards.put("registered", new Stat(c.registered(), c.registeredPercent(), null, null, c.students() - c.registered(), (c.students() - c.registered()) + " not registered",
                null, null, null, null, null, null, null, null, open("students", "centreId", id, "registered", "true"), open("students", "centreId", id, "registered", "false")));
        cards.put("activeThisWeek", new Stat(null, c.weeklyActivePercent(), activeChange, Labels.change(activeChange, " pts", "last week"), null, null, null, null, null,
                null, null, null, null, null, open("students", "centreId", id, "active", "true"), open("students", "centreId", id, "active", "false")));
        Stat inactive = new Stat(c.inactive(), null, null, null, null, null, c.inactive() + " inactive " + (c.inactive() == 1 ? "student" : "students"),
                "No activity for " + u.inactiveDays() + " days", null, null, null, null, null, u.inactiveDays(), open("students", "centreId", id, "inactive", "true"), null);
        List<LiveRow> live = (c.liveThisWeek() == null ? List.<LiveThisWeek>of() : c.liveThisWeek()).stream()
                .map(l -> new LiveRow(l.classId(), l.courseId(), l.courseCode(), l.startsAt(), Labels.classTime(l.startsAt()), l.students())).toList();
        CentreNewSession ns = c.registered() == 0 ? new CentreNewSession(c.students(), u.semester() == null ? null : u.semester().registrationOpensOn(),
                u.semester() == null ? null : u.semester().registrationClosesOn(), c.rooms(), c.computers()) : null;
        Instant at = st.get().computedAt();
        return new CoordinatorDashboard(brief, sem(u), c.students() == 0 ? "NO_DATA" : "READY", cards, inactive, live, ns, at, label(at));
    }

    // ------------------------------------------------------------------ DR-01

    public DirectorDashboard director(CurrentUser cu) {
        access.requireWide(cu);
        Optional<Stored> st = store.university();
        if (st.isEmpty()) return new DirectorDashboard(null, "NO_DATA", 0, Map.of(), null, null, null, null, null, null, null, null);
        University u = st.get().university();
        List<Centre> centres = store.centres();
        UUID semId = u.semester() == null ? null : u.semester().id();
        int week = u.semester() == null ? 1 : u.semester().week();
        Integer studentsChange = previous(u.semester(), true).flatMap(p -> store.totals(p.id(), Snapshot.ALL))
                .map(t -> t.students() == 0 ? null : (int) Math.round((u.students() - t.students()) * 100.0 / t.students())).orElse(null);
        Integer activeChange = weekChange(semId, Snapshot.ALL, week);
        Map<String, Stat> cards = new LinkedHashMap<>();
        cards.put("students", new Stat(u.students(), null, studentsChange, Labels.change(studentsChange, "%", "last session"), null, null, null, null, null, null, null,
                null, null, null, open("centres", "sort", "students"), null));
        cards.put("feePaid", new Stat(u.feePaid(), Aggregator.pct(u.feePaid(), u.students()), null, null, u.students() - u.feePaid(), (u.students() - u.feePaid()) + " not paid",
                null, null, null, null, null, null, null, null, open("centres", "sort", "feePaid"), null));
        cards.put("weeklyActive", new Stat(null, u.weeklyActivePercent(), activeChange, Labels.change(activeChange, " pts", "last week"), null, null, null, null, null,
                u.weeklyActiveTarget(), null, null, null, null, open("centres", "sort", "weeklyActive"), null));
        ResultsInfo r = u.results();
        if (r != null) {
            cards.put("resultsWaiting", new Stat(r.facultiesWaiting(), null, null, null, r.coursesWaiting(), r.coursesWaiting() + " courses in the approval chain",
                    r.facultiesWaiting() + (r.facultiesWaiting() == 1 ? " faculty" : " faculties"), "in the approval chain", "faculties", null, null, r.semesterLabel(),
                    null, null, null, null));
        }
        List<Bar> lowest = centres.stream().filter(c -> c.weeklyActivePercent() != null).sorted(Comparator.comparing(Centre::weeklyActivePercent).thenComparing(Centre::name))
                .limit(6).map(c -> new Bar(c.id(), c.name(), c.weeklyActivePercent(), null)).toList();
        int withNumber = (int) centres.stream().filter(c -> c.weeklyActivePercent() != null).count();
        Bars active = new Bars(lowest, "Week " + week + " · lowest " + lowest.size() + " of " + withNumber, open("centres", "sort", "weeklyActive", "dir", "asc"));
        ReadinessCounts rc = u.readiness();
        ReadinessView rv = rc == null ? null : new ReadinessView(rc.total(), rc.contentThisWeek(), rc.liveThisWeek(), rc.noContent2Weeks(), List.of(
                new ReadinessRow("CONTENT_THIS_WEEK", "Courses with this week's content", rc.contentThisWeek(), rc.total(), open("courses", "filter", "CONTENT_THIS_WEEK")),
                new ReadinessRow("LIVE_THIS_WEEK", "Courses with a live class this week", rc.liveThisWeek(), rc.total(), open("courses", "filter", "LIVE_THIS_WEEK")),
                new ReadinessRow("NO_CONTENT", "Courses with no content for 2 weeks", rc.noContent2Weeks(), rc.total(), open("courses", "filter", "NO_CONTENT"))));
        Chain chain = r == null ? null : new Chain(r.semesterLabel(), r.chain());
        List<Bar> pass = centres.stream().filter(c -> c.passRate() != null).sorted(Comparator.comparing(Centre::passRate).thenComparing(Centre::name)).limit(3)
                .map(c -> new Bar(c.id(), c.name(), null, c.passRate())).toList();
        Bars passBars = new Bars(pass, "Pass rate by centre · lowest " + pass.size(), open("centres", "sort", "passRate", "dir", "asc"));
        NewSessionWide ns = u.registered() == 0 ? new NewSessionWide(centres.stream().sorted(Comparator.comparing(Centre::students).reversed())
                .map(c -> new NewSessionRow(c.id(), c.name(), c.students(), c.feePaid(), c.registered())).toList(),
                u.semester() == null ? null : u.semester().registrationOpensOn(), u.semester() == null ? null : u.semester().registrationClosesOn()) : null;
        Instant at = st.get().computedAt();
        return new DirectorDashboard(sem(u), u.students() == 0 ? "NO_DATA" : "READY", u.centreCount(), cards, active, trend(store.weekly(semId, Snapshot.ALL), u.semester()),
                rv, chain, passBars, ns, at, label(at));
    }

    // ------------------------------------------------------------------ DR-02

    public CentreDetail centre(CurrentUser cu, UUID centreId) {
        access.requireCentre(cu, centreId);
        Stored st = store.university().orElseThrow(ApiException::notFound);
        Centre c = store.centre(centreId).orElseThrow(ApiException::notFound);
        University u = st.university();
        UUID semId = u.semester() == null ? null : u.semester().id();
        int week = u.semester() == null ? 1 : u.semester().week();
        String id = centreId.toString();
        Map<String, Stat> cards = new LinkedHashMap<>();
        cards.put("students", Stat.of(c.students(), open("students", "centreId", id)));
        cards.put("feePaid", new Stat(c.feePaid(), c.feePaidPercent(), null, null, c.students() - c.feePaid(), (c.students() - c.feePaid()) + " not paid", null, null, null,
                null, null, null, null, null, open("students", "centreId", id, "fee", "PAID"), open("students", "centreId", id, "fee", "NOT_PAID")));
        Integer ch = weekChange(semId, centreId, week);
        cards.put("weeklyActive", new Stat(null, c.weeklyActivePercent(), ch, Labels.change(ch, " pts", "last week"), null, null, null, null, null, null, null, null,
                u.weeklyActivePercent(), null, open("students", "centreId", id, "active", "true"), open("students", "centreId", id, "active", "false")));
        cards.put("inactive", new Stat(c.inactive(), null, null, null, null, null, null, "No activity for " + u.inactiveDays() + " days", null, null, null, null, null,
                u.inactiveDays(), open("students", "centreId", id, "inactive", "true"), null));
        cards.put("passRate", new Stat(c.passRate(), null, null, null, null, null, null, null, null, null, null, u.results() == null ? null : u.results().semesterLabel(),
                u.results() == null ? null : u.results().passRate(), null, null, null));
        return new CentreDetail(item(c), cards, new CentreTrend(points(store.weekly(semId, centreId)), points(store.weekly(semId, Snapshot.ALL))), st.computedAt(),
                label(st.computedAt()));
    }

    static List<TrendPoint> points(List<Point> ps) {
        return ps.stream().map(p -> new TrendPoint(p.week(), p.percent())).toList();
    }

    static CentreItem item(Centre c) {
        return new CentreItem(c.id(), c.code(), c.name(), c.coordinator(), c.coordinator() == null ? "No coordinator" : c.coordinator().name(), c.students(), c.registered(),
                c.feePaid(), c.feePaidPercent(), c.weeklyActivePercent(), c.inactive(), c.computers(), c.rooms(), c.passRate(), c.status(), Labels.status(c.status()),
                c.needsAttention());
    }

    // ------------------------------------------------------------------ DR-03b

    public CourseDetail course(CurrentUser cu, UUID courseId) {
        access.requireWide(cu);
        Stored st = store.university().orElseThrow(ApiException::notFound);
        Course c = store.course(courseId).orElseThrow(ApiException::notFound);
        return new CourseDetail(ListService.courseItem(c), c.weeks(), new LiveSummary(c.liveHeld(), c.liveScheduled(), c.liveAttendancePercent()), c.byCentre(),
                c.passRate(), st.computedAt(), label(st.computedAt()));
    }

    // ------------------------------------------------------------------ MG-01, MG-05

    public ManagementOverview management(CurrentUser cu) {
        access.requireWide(cu);
        Optional<Stored> st = store.university();
        if (st.isEmpty()) return new ManagementOverview(null, null, Map.of(), List.of(), null, List.of(), null, null);
        University u = st.get().university();
        UUID semId = u.semester() == null ? null : u.semester().id();
        Optional<StoreRepository.Totals> last = previous(u.semester(), true).flatMap(p -> store.totals(p.id(), Snapshot.ALL));
        Integer studentsChange = last.map(t -> t.students() == 0 ? null : (int) Math.round((u.students() - t.students()) * 100.0 / t.students())).orElse(null);
        Map<String, Stat> cards = new LinkedHashMap<>();
        cards.put("students", new Stat(u.students(), null, studentsChange, Labels.change(studentsChange, "%", "last session"), null, null, null, null, null, null, null,
                null, null, null, open("centres", "sort", "students"), null));
        cards.put("centres", Stat.of(u.centreCount(), open("centres")));
        cards.put("weeklyActive", new Stat(null, u.weeklyActivePercent(), null, null, null, null, null, null, null, u.weeklyActiveTarget(), "target " + u.weeklyActiveTarget() + "%",
                null, null, null, open("centres", "sort", "weeklyActive", "dir", "asc"), null));
        ResultsInfo r = u.results();
        Integer passChange = r == null || r.passRate() == null ? null : last.map(StoreRepository.Totals::passRate).map(p -> r.passRate() - p).orElse(null);
        cards.put("passRate", new Stat(r == null ? null : r.passRate(), null, passChange, Labels.change(passChange, " pts", "last session"), null, null, null, null, null, null,
                null, r == null ? null : r.semesterLabel(), null, null, open("programmes", "sort", "passRate", "dir", "asc"), null));
        List<Indicator> ind = new ArrayList<>();
        ind.add(new Indicator("STUDENTS_PER_LECTURER", "Students per lecturer", str(u.studentsPerLecturer()),
                last.map(t -> t.lecturers() == null || t.lecturers() == 0 ? null : String.valueOf(Math.round(t.students() / (double) t.lecturers()))).orElse(null),
                "NUC guide for ODL: 60 or fewer"));
        ind.add(new Indicator("FULL_CONTENT", "Courses with full content", u.fullContentPercent() == null ? null : u.fullContentPercent() + "%",
                last.map(StoreRepository.Totals::fullContentPercent).map(p -> p + "%").orElse(null), null));
        ind.add(new Indicator("RESULTS_PUBLISHED", "Results published" + (r == null || r.semesterLabel() == null ? "" : " · " + r.semesterLabel()),
                r == null || r.sheets() == 0 ? null : r.published() + " of " + r.sheets() + " courses",
                last.filter(t -> t.resultsTotal() != null && t.resultsTotal() > 0).map(t -> t.resultsPublished() + " of " + t.resultsTotal() + " courses").orElse(null), null));
        Instant at = st.get().computedAt();
        return new ManagementOverview(sem(u), u.semester() == null ? null : u.semester().sessionName(), cards, u.byFaculty(),
                trend(store.weekly(semId, Snapshot.ALL), u.semester()), ind, at, label(at));
    }

    static String str(Integer i) {
        return i == null ? null : String.valueOf(i);
    }

    public ResultsView results(CurrentUser cu) {
        access.requireWide(cu);
        Optional<Stored> st = store.university();
        if (st.isEmpty() || st.get().university().results() == null) return new ResultsView(null, null, List.of(), List.of(), new Publication(0, 0, 0, 0), null, null);
        ResultsInfo r = st.get().university().results();
        Instant at = st.get().computedAt();
        return new ResultsView(r.semesterLabel(), r.passRate(), r.byFaculty(), r.byProgramme(), new Publication(r.sheets(), r.published(), r.inChain(), r.draft()), at,
                label(at));
    }

    /** For the lists: centres in the caller's scope. */
    List<Centre> centresIn(AccessService.Scope s) {
        return store.centres().stream().filter(c -> s.sees(c.id())).collect(Collectors.toList());
    }
}
