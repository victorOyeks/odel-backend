package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.entity.Snapshot.*;
import com.odel.reporting.entity.StudentRow;
import com.odel.reporting.repository.StoreRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reports (DR-04, MG-02, CD-09) and the exports of DR-02, DR-03 and DR-06: a table worked out from the store, previewed (first 200
 * rows) or downloaded as Excel or PDF. Fees are paid / not paid only. A coordinator's reports cover her centres only.
 */
@Service
public class ReportService {
    public static final int PREVIEW_ROWS = 200;
    private final StoreRepository store;
    private final ListService lists;
    private final AccessService access;
    private final PeerClient peers;
    private final AuditService audit;
    private final Clock clock;

    public ReportService(StoreRepository store, ListService lists, AccessService access, PeerClient peers, AuditService audit, Clock clock) {
        this.store = store;
        this.lists = lists;
        this.access = access;
        this.peers = peers;
        this.audit = audit;
        this.clock = clock;
    }

    static final List<String> BY_STUDENT_GROUPS = List.of("CENTRE", "PROGRAMME", "LEVEL");
    static final List<String> STUDENT_FILTERS = List.of("centreId", "programmeId", "level");
    static final List<ReportType> TYPES = List.of(
            new ReportType("ENROLMENT", "Enrolment", BY_STUDENT_GROUPS, STUDENT_FILTERS),
            new ReportType("ATTENDANCE", "Attendance", BY_STUDENT_GROUPS, STUDENT_FILTERS),
            new ReportType("FEES", "Fee status (paid or not)", BY_STUDENT_GROUPS, STUDENT_FILTERS),
            new ReportType("RESULTS", "Results (pass rate)", List.of("CENTRE", "PROGRAMME", "COURSE"), List.of()),
            new ReportType("ENGAGEMENT", "Engagement", BY_STUDENT_GROUPS, STUDENT_FILTERS),
            new ReportType("STUDENTS", "Students list", List.of(), List.of("centreId", "programmeId", "level", "fee", "registered", "active", "inactive", "q")),
            new ReportType("CENTRES", "All centres", List.of(), List.of("status", "q")),
            new ReportType("COURSES", "Course readiness", List.of(), List.of("filter", "q")));
    static final Set<String> COORDINATOR_TYPES = Set.of("STUDENTS", "ATTENDANCE", "FEES", "ENGAGEMENT");

    public record Params(String groupBy, UUID centreId, UUID programmeId, Integer level, String fee, String registered, String active, String inactive,
                         String filter, String status, String q) {}

    public record Table(String type, String title, List<Column> columns, List<List<Object>> rows, List<Object> totals, String fileName) {}

    public ReportTypes types(CurrentUser cu) {
        AccessService.Scope s = access.scope(cu);
        return new ReportTypes(TYPES.stream().filter(t -> s.wide() || COORDINATOR_TYPES.contains(t.type())).toList());
    }

    ReportType type(AccessService.Scope s, String type) {
        String t = type == null ? "" : type.toUpperCase(Locale.ROOT);
        ReportType rt = TYPES.stream().filter(x -> x.type().equals(t)).findFirst().orElseThrow(ApiException::notFound);
        if (!s.wide() && !COORDINATOR_TYPES.contains(rt.type())) throw AccessService.notYourCentre(s, null);
        return rt;
    }

    public ReportPreview preview(CurrentUser cu, String type, Params p) {
        Table t = build(cu, type, p);
        Instant at = store.university().map(StoreRepository.Stored::computedAt).orElse(null);
        boolean more = t.rows().size() > PREVIEW_ROWS;
        return new ReportPreview(t.type(), t.title(), t.columns(), more ? t.rows().subList(0, PREVIEW_ROWS) : t.rows(), t.totals(), t.rows().size(), more, at,
                Labels.when(at, clock.instant()));
    }

    public record File(byte[] bytes, String fileName, String contentType) {}

    public File download(CurrentUser cu, String type, String format, Params p) {
        String f = format == null ? "xlsx" : format.toLowerCase(Locale.ROOT);
        if (!f.equals("xlsx") && !f.equals("pdf")) throw ApiException.badRequest("invalid", "Choose Excel (xlsx) or PDF (pdf).");
        Table t = build(cu, type, p);
        List<String> header = t.columns().stream().map(Column::label).toList();
        Optional<StoreRepository.Stored> st = store.university();
        byte[] bytes;
        if (f.equals("xlsx")) {
            List<List<Object>> rows = new ArrayList<>(t.rows());
            if (t.totals() != null) rows.add(t.totals());
            bytes = XlsxWriter.write(t.title(), header, rows);
        } else {
            String sub = st.map(x -> (x.university().semester() == null ? "" : x.university().semester().label() + " · ") + "Worked out "
                    + Labels.when(x.computedAt(), clock.instant())).orElse(null);
            bytes = PdfTable.write(peers.universityName(), t.title(), sub, header, t.rows(), t.totals());
        }
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "REPORT_DOWNLOADED", "report", null,
                "Downloaded " + t.title() + " (" + f.toUpperCase(Locale.ROOT) + ")", null, Map.of("type", t.type(), "format", f, "rows", t.rows().size(),
                "filters", filters(p))));
        return new File(bytes, t.fileName() + "." + f, f.equals("xlsx") ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "application/pdf");
    }

    static Map<String, Object> filters(Params p) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (p.groupBy() != null) m.put("groupBy", p.groupBy());
        if (p.centreId() != null) m.put("centreId", p.centreId().toString());
        if (p.programmeId() != null) m.put("programmeId", p.programmeId().toString());
        if (p.level() != null) m.put("level", p.level());
        if (p.filter() != null) m.put("filter", p.filter());
        return m;
    }

    public Table build(CurrentUser cu, String type, Params p) {
        AccessService.Scope s = access.scope(cu);
        ReportType rt = type(s, type);
        String semester = store.university().map(x -> x.university().semester() == null ? "" : " · " + x.university().semester().label()).orElse("");
        return switch (rt.type()) {
            case "STUDENTS" -> students(cu, p, semester);
            case "CENTRES" -> centres(cu, p, semester);
            case "COURSES" -> courses(cu, p, semester);
            case "RESULTS" -> results(p);
            default -> grouped(cu, rt, p, semester);
        };
    }

    static String group(ReportType rt, String groupBy) {
        if (rt.groupBy().isEmpty()) return null;
        String g = groupBy == null || groupBy.isBlank() ? rt.groupBy().get(0) : groupBy.toUpperCase(Locale.ROOT);
        if (!rt.groupBy().contains(g)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose one of: " + rt.groupBy().stream().map(x -> x.toLowerCase(Locale.ROOT))
                    .collect(Collectors.joining(", ")) + ".", Map.of("groupBy", "Not available for this report."));
        }
        return g;
    }

    static String by(String g) {
        return switch (g) {
            case "CENTRE" -> "centre";
            case "PROGRAMME" -> "programme";
            case "LEVEL" -> "level";
            default -> "course";
        };
    }

    /** ENROLMENT, ATTENDANCE, FEES, ENGAGEMENT: the students in scope grouped by centre, programme or level. */
    Table grouped(CurrentUser cu, ReportType rt, Params p, String semester) {
        String g = group(rt, p.groupBy());
        List<StudentRow> rows = store.allStudents(lists.studentQuery(cu, p.centreId(), p.programmeId(), p.level(), null, null, null, null, null, null, null, 0, 0));
        Function<StudentRow, String> key = switch (g) {
            case "CENTRE" -> r -> r.centreName() == null ? "No centre" : r.centreName();
            case "PROGRAMME" -> r -> r.programmeName() == null ? "No programme" : r.programmeName();
            default -> r -> r.level() == null ? "No level" : r.level() + " level";
        };
        Map<String, List<StudentRow>> groups = new TreeMap<>(rows.stream().collect(Collectors.groupingBy(key)));
        List<Column> cols;
        Function<List<StudentRow>, List<Object>> line;
        String title;
        switch (rt.type()) {
            case "ENROLMENT" -> {
                title = "Enrolment by " + by(g);
                cols = List.of(new Column("group", label(g)), new Column("students", "Students"), new Column("registered", "Registered"),
                        new Column("registeredPercent", "Registered %"), new Column("notRegistered", "Not registered"));
                line = l -> {
                    long reg = l.stream().filter(StudentRow::registered).count();
                    return List.of(l.size(), reg, nz(Aggregator.pct(reg, l.size())), l.size() - reg);
                };
            }
            case "ATTENDANCE" -> {
                title = "Attendance by " + by(g);
                cols = List.of(new Column("group", label(g)), new Column("students", "Students"), new Column("attendance", "Average attendance %"),
                        new Column("below50", "Below 50 %"), new Column("noRecord", "No attendance taken yet"));
                line = l -> {
                    List<Integer> a = l.stream().map(StudentRow::attendancePercent).filter(Objects::nonNull).toList();
                    Integer avg = a.isEmpty() ? null : (int) Math.round(a.stream().mapToInt(Integer::intValue).average().orElse(0));
                    return Arrays.asList(l.size(), avg == null ? "–" : avg, a.stream().filter(x -> x < 50).count(), l.size() - a.size());
                };
            }
            case "FEES" -> {
                title = "Fee status by " + by(g);
                cols = List.of(new Column("group", label(g)), new Column("students", "Students"), new Column("paid", "Paid"), new Column("notPaid", "Not paid"),
                        new Column("paidPercent", "Paid %"));
                line = l -> {
                    long paid = l.stream().filter(StudentRow::feePaid).count();
                    return List.of(l.size(), paid, l.size() - paid, nz(Aggregator.pct(paid, l.size())));
                };
            }
            default -> {
                title = "Engagement by " + by(g);
                cols = List.of(new Column("group", label(g)), new Column("students", "Students"), new Column("weeklyActive", "Active this week %"),
                        new Column("inactive", "Inactive"), new Column("neverActive", "Never active"));
                line = l -> List.of(l.size(), nz(Aggregator.pct(l.stream().filter(StudentRow::activeWeek).count(), l.size())),
                        l.stream().filter(StudentRow::inactive).count(), l.stream().filter(r -> r.lastActiveAt() == null).count());
            }
        }
        List<List<Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<StudentRow>> e : groups.entrySet()) {
            List<Object> r = new ArrayList<>();
            r.add(e.getKey());
            r.addAll(line.apply(e.getValue()));
            out.add(r);
        }
        List<Object> totals = new ArrayList<>();
        totals.add("All");
        totals.addAll(line.apply(rows));
        return new Table(rt.type(), title + semester, cols, out, totals, slug(title));
    }

    static Object nz(Integer i) {
        return i == null ? "–" : i;
    }

    static String label(String g) {
        return switch (g) {
            case "CENTRE" -> "Centre";
            case "PROGRAMME" -> "Programme";
            case "LEVEL" -> "Level";
            default -> "Course";
        };
    }

    static String slug(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }

    Table students(CurrentUser cu, Params p, String semester) {
        List<StudentRow> rows = store.allStudents(lists.studentQuery(cu, p.centreId(), p.programmeId(), p.level(), p.fee(), p.registered(), p.active(), p.inactive(),
                p.q(), null, null, 0, 0));
        Instant now = clock.instant();
        List<Column> cols = List.of(new Column("matric", "Matric number"), new Column("name", "Name"), new Column("programme", "Programme"), new Column("level", "Level"),
                new Column("centre", "Centre"), new Column("registered", "Registered"), new Column("fee", "Fee"), new Column("lastActive", "Last active"),
                new Column("attendance", "Attendance %"));
        List<List<Object>> out = rows.stream().map(r -> Arrays.<Object>asList(r.matricNumber(), r.fullName(), r.programmeName(), r.level(), r.centreName(),
                r.registered() ? "Yes" : "No", r.feePaid() ? "Paid" : "Not paid", Labels.lastActive(r.lastActiveAt(), now),
                r.attendancePercent() == null ? "–" : r.attendancePercent())).toList();
        String where = p.centreId() != null && !rows.isEmpty() && rows.get(0).centreName() != null ? " · " + rows.get(0).centreName() : "";
        return new Table("STUDENTS", "Students" + where + semester, cols, out, null, slug("students" + where));
    }

    Table centres(CurrentUser cu, Params p, String semester) {
        List<Centre> cs = lists.centresFor(cu, "students", null, p.status(), p.q());
        List<Column> cols = List.of(new Column("centre", "Centre"), new Column("coordinator", "Coordinator"), new Column("students", "Students"),
                new Column("feePaid", "Fee paid %"), new Column("weeklyActive", "Weekly active %"), new Column("computers", "Computers"),
                new Column("passRate", "Pass rate (last sem.) %"), new Column("status", "Status"));
        List<List<Object>> out = cs.stream().map(c -> Arrays.<Object>asList(c.name(), c.coordinator() == null ? "No coordinator" : c.coordinator().name(), c.students(),
                nz(c.feePaidPercent()), nz(c.weeklyActivePercent()), c.computers(), nz(c.passRate()), Labels.status(c.status()))).toList();
        return new Table("CENTRES", "All centres" + semester, cols, out, null, "centres");
    }

    Table courses(CurrentUser cu, Params p, String semester) {
        List<Course> cs = lists.coursesFor(cu, p.filter(), p.q());
        List<Column> cols = List.of(new Column("course", "Course"), new Column("lecturer", "Lecturer"), new Column("lastContent", "Last content"),
                new Column("live", "Live classes"), new Column("students", "Students"), new Column("results", "Results"));
        List<List<Object>> out = cs.stream().map(c -> Arrays.<Object>asList(c.code() + " · " + c.title(), c.lecturer() == null ? "No lecturer yet" : c.lecturer().name(),
                c.lastContent() == null ? "None yet" : Labels.week(c.lastContent().number(), c.lastContent().opensOn()), c.liveHeld() + " of " + c.liveWeeks(), c.students(),
                Labels.results(c.resultsStatus(), c.resultsStep()))).toList();
        return new Table("COURSES", "Course readiness" + semester, cols, out, null, "course-readiness");
    }

    Table results(Params p) {
        ReportType rt = TYPES.stream().filter(x -> x.type().equals("RESULTS")).findFirst().orElseThrow();
        String g = group(rt, p.groupBy());
        Optional<StoreRepository.Stored> st = store.university();
        String sem = st.map(x -> x.university().results() == null || x.university().results().semesterLabel() == null ? "" : " · " + x.university().results().semesterLabel())
                .orElse("");
        List<Column> cols = List.of(new Column("group", label(g)), new Column("students", "Students"), new Column("passRate", "Pass rate %"));
        List<List<Object>> out = switch (g) {
            case "CENTRE" -> store.centres().stream().sorted(Comparator.comparing(Centre::name))
                    .map(c -> Arrays.<Object>asList(c.name(), c.students(), nz(c.passRate()))).toList();
            case "PROGRAMME" -> store.programmes().stream().sorted(Comparator.comparing(Programme::name))
                    .map(c -> Arrays.<Object>asList(c.name(), c.students(), nz(c.passRate()))).toList();
            default -> store.courses().stream().sorted(Comparator.comparing(Course::code))
                    .map(c -> Arrays.<Object>asList(c.code() + " · " + c.title(), c.students(), nz(c.passRate()))).toList();
        };
        Integer all = st.map(x -> x.university().results() == null ? null : x.university().results().passRate()).orElse(null);
        return new Table("RESULTS", "Results by " + by(g) + sem, cols, out, Arrays.asList("All", st.map(x -> x.university().students()).orElse(0), nz(all)),
                slug("results by " + by(g)));
    }

    /** MG-01 "Download overview (PDF)": the overview's numbers on one page. */
    public File overviewPdf(CurrentUser cu, ManagementOverview o) {
        List<List<Object>> rows = new ArrayList<>();
        o.cards().forEach((k, s) -> rows.add(Arrays.asList(switch (k) {
            case "students" -> "Students";
            case "centres" -> "Study centres";
            case "weeklyActive" -> "Weekly active %";
            default -> "Pass rate %" + (s.semesterLabel() == null ? "" : " · " + s.semesterLabel());
        }, s.value() != null ? s.value() : s.percent() != null ? s.percent() : "–", s.changeLabel() == null ? (s.targetLabel() == null ? "" : s.targetLabel()) : s.changeLabel())));
        for (FacultyCount f : o.byFaculty() == null ? List.<FacultyCount>of() : o.byFaculty()) rows.add(Arrays.asList("Students · " + f.name(), f.students(), ""));
        for (Indicator i : o.indicators()) rows.add(Arrays.asList(i.label(), i.thisSession() == null ? "–" : i.thisSession(), i.lastSession() == null ? "" : "Last session: " + i.lastSession()));
        String sub = (o.semester() == null ? "" : o.semester().label() + " · ") + "Read-only · worked out " + (o.computedAtLabel() == null ? "–" : o.computedAtLabel());
        byte[] bytes = PdfTable.write(peers.universityName(), "ODeL at a glance", sub, List.of("Indicator", "This session", "Note"), rows, null);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "REPORT_DOWNLOADED", "report", null, "Downloaded the ODeL overview (PDF)", null,
                Map.of("type", "OVERVIEW", "format", "pdf")));
        String session = o.sessionLabel() == null ? "" : "-" + o.sessionLabel().replace('/', '-');
        return new File(bytes, "odel-overview" + session + ".pdf", "application/pdf");
    }
}
