package com.odel.reporting.service;

import com.odel.reporting.dto.PeerDtos.*;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.entity.Snapshot.*;
import com.odel.reporting.entity.StudentRow;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Works out the reporting store from what one refresh read (a pure function of {@link Sources}). Definitions are those of
 * docs/api-b7-reporting.md "Words": activity, weekly active, inactivity (decided at night, cleared by new activity at once), attendance,
 * pass rate and course readiness.
 */
public final class Aggregator {
    public static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");

    private Aggregator() {}

    public static Integer pct(long part, long whole) {
        return whole <= 0 ? null : (int) Math.round(part * 100.0 / whole);
    }

    /** Whole weeks since the semester started, plus one (week 1 is the first week; never below 1). */
    public static int week(LocalDate startsOn, LocalDate today) {
        if (startsOn == null || today.isBefore(startsOn)) return 1;
        return (int) (ChronoUnit.DAYS.between(startsOn, today) / 7) + 1;
    }

    public static Snapshot compute(Sources s) {
        LocalDate today = LocalDate.ofInstant(s.now(), LAGOS);
        Instant weekAgo = s.now().minus(Duration.ofDays(7));
        Instant monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(LAGOS).toInstant();
        Instant nextMonday = monday.plus(Duration.ofDays(7));
        SemesterItem sem = s.semester();
        LocalDate semStart = sem == null ? null : sem.startsOn();
        int week = week(semStart, today);

        // ---- who is counted, where: current students only (a suspended student or a graduate is not in this semester's numbers)
        List<StudentRef> roster = s.roster().stream().filter(student -> isCurrentStudent(student)).toList();
        Map<UUID, RegistrationRow> reg = new HashMap<>();
        for (RegistrationRow r : s.registrations()) if (r.studentId() != null) reg.put(r.studentId(), r);
        Map<UUID, UUID> centreOf = new HashMap<>();
        for (StudentRef r : roster) {
            RegistrationRow rr = reg.get(r.id());
            centreOf.put(r.id(), rr != null && rr.centreId() != null ? rr.centreId() : r.centreId());
        }
        Map<UUID, String> centreNames = new HashMap<>();
        for (CentreRef c : s.centres()) centreNames.put(c.id(), c.name());

        // ---- activity: sign-ins, content (per course), live (per course), tutorial check-ins
        Map<UUID, Instant> last = new HashMap<>(s.signIns());
        Map<UUID, Map<UUID, Instant>> courseActivity = new HashMap<>();
        for (ContentActivity a : s.content()) {
            if (a.studentId() == null || a.lastSeenAt() == null) continue;
            last.merge(a.studentId(), a.lastSeenAt(), Aggregator::later);
            if (a.courseId() != null) courseActivity.computeIfAbsent(a.courseId(), k -> new HashMap<>()).merge(a.studentId(), a.lastSeenAt(), Aggregator::later);
        }
        Map<UUID, int[]> attendance = new HashMap<>();                       // studentId → [attended, total]
        Map<UUID, Map<UUID, int[]>> courseLive = new HashMap<>();            // courseId → studentId → [present, total]
        for (LiveAttendance a : s.live()) {
            if (a.studentId() == null) continue;
            int[] n = attendance.computeIfAbsent(a.studentId(), k -> new int[2]);
            n[0] += a.present();
            n[1] += a.total();
            if (a.courseId() != null) {
                int[] c = courseLive.computeIfAbsent(a.courseId(), k -> new HashMap<>()).computeIfAbsent(a.studentId(), k -> new int[2]);
                c[0] += a.present();
                c[1] += a.total();
            }
            if (a.lastAttendedAt() != null) {
                last.merge(a.studentId(), a.lastAttendedAt(), Aggregator::later);
                if (a.courseId() != null) courseActivity.computeIfAbsent(a.courseId(), k -> new HashMap<>()).merge(a.studentId(), a.lastAttendedAt(), Aggregator::later);
            }
        }
        for (CheckIn c : s.checkIns()) {
            if (c.studentId() == null || c.status() == null) continue;
            boolean came = "PRESENT".equals(c.status()) || "LATE".equals(c.status());
            int[] n = attendance.computeIfAbsent(c.studentId(), k -> new int[2]);
            n[1]++;
            if (came) {
                n[0]++;
                if (c.at() != null) last.merge(c.studentId(), c.at(), Aggregator::later);
            }
        }

        // ---- students
        List<StudentRow> students = new ArrayList<>(roster.size());
        for (StudentRef r : roster) {
            RegistrationRow rr = reg.get(r.id());
            Instant la = last.get(r.id());
            LocalDate from = la != null ? LocalDate.ofInstant(la, LAGOS) : semStart;
            int days = from == null || from.isAfter(today) ? 0 : (int) ChronoUnit.DAYS.between(from, today);
            boolean overdue = days >= s.inactiveDays();
            Boolean before = s.previousInactive().get(r.id());
            boolean inactive = s.nightly() || before == null ? overdue : before && overdue;
            int[] att = attendance.get(r.id());
            UUID centre = centreOf.get(r.id());
            students.add(new StudentRow(r.id(), r.userId(), r.matricNumber(), r.fullName(), r.programmeId(), r.programmeCode(), r.programmeName(), r.level(),
                    centre, centre == null ? r.centreName() : centreNames.getOrDefault(centre, r.centreName()), r.status(), rr != null,
                    rr == null ? 0 : rr.courseCount(), rr == null ? 0 : rr.totalUnits(), s.paid().contains(r.id()), la,
                    la != null && la.isAfter(weekAgo), inactive, days, att == null ? null : pct(att[0], att[1])));
        }
        boolean anyRegistered = students.stream().anyMatch(StudentRow::registered);

        // ---- pass rates (results semester, published sheets)
        Map<UUID, int[]> passByCentre = new HashMap<>(), passByProgramme = new HashMap<>(), passByCourse = new HashMap<>();
        int[] passAll = new int[2];
        for (Outcome o : n(s.results().outcomes())) {
            add(passByCentre, o.centreId(), o);
            add(passByProgramme, o.programmeId(), o);
            add(passByCourse, o.courseId(), o);
            passAll[0] += o.graded();
            passAll[1] += o.passed();
        }

        // ---- live classes this week, held
        Map<UUID, List<LiveClass>> classesByCourse = s.classes().stream().filter(c -> c.courseId() != null && !c.cancelled())
                .collect(Collectors.groupingBy(LiveClass::courseId));
        Map<UUID, String> courseCodes = new HashMap<>();
        for (TaughtCourse t : s.teaching()) if (t.course() != null) courseCodes.put(t.course().id(), t.course().code());
        Map<UUID, Set<UUID>> courseStudents = new HashMap<>();
        for (RegistrationRow r : s.registrations()) {
            for (UUID c : r.courseIds() == null ? List.<UUID>of() : r.courseIds()) courseStudents.computeIfAbsent(c, k -> new HashSet<>()).add(r.studentId());
        }

        // ---- centres
        Map<UUID, Integer> computers = new HashMap<>(), rooms = new HashMap<>();
        for (CbtCentre c : s.cbtCentres()) {
            List<CbtRoom> rs = c.rooms() == null ? List.of() : c.rooms();
            computers.put(c.id(), rs.stream().mapToInt(CbtRoom::computers).sum());
            rooms.put(c.id(), rs.size());
        }
        Map<UUID, List<StudentRow>> byCentre = students.stream().filter(r -> r.centreId() != null).collect(Collectors.groupingBy(StudentRow::centreId));
        List<Centre> centres = new ArrayList<>();
        Map<UUID, Integer> weekly = new HashMap<>(), byScope = new HashMap<>();
        for (CentreRef c : s.centres()) {
            List<StudentRow> rs = byCentre.getOrDefault(c.id(), List.of());
            Counts k = counts(rs, anyRegistered);
            UUID coord = s.coordinators().get(c.id());
            Ref coordinator = coord == null ? null : new Ref(coord, s.staffNames().getOrDefault(coord, "Coordinator"));
            Integer pass = rate(passByCentre.get(c.id()));
            String status = k.registered == 0 ? "NO_DATA" : k.weekly == null ? "NO_DATA"
                    : k.weekly < 50 ? "NEEDS_A_CALL" : k.weekly < s.weeklyActiveTarget() ? "LOW_ACTIVITY" : "HEALTHY";
            boolean attention = coordinator == null || status.equals("NEEDS_A_CALL") || status.equals("LOW_ACTIVITY");
            Set<UUID> here = rs.stream().map(StudentRow::studentId).collect(Collectors.toSet());
            List<LiveThisWeek> live = new ArrayList<>();
            for (Map.Entry<UUID, List<LiveClass>> e : classesByCourse.entrySet()) {
                for (LiveClass lc : e.getValue()) {
                    if (lc.startsAt() == null || lc.startsAt().isBefore(monday) || !lc.startsAt().isBefore(nextMonday)) continue;
                    int n = (int) courseStudents.getOrDefault(e.getKey(), Set.of()).stream().filter(here::contains).count();
                    if (n > 0) live.add(new LiveThisWeek(lc.classId(), e.getKey(), courseCodes.get(e.getKey()), lc.startsAt(), n));
                }
            }
            live.sort(Comparator.comparing(LiveThisWeek::startsAt));
            centres.add(new Centre(c.id(), c.code(), c.name(), coordinator, rs.size(), k.registered, k.paid, pct(k.paid, rs.size()), pct(k.registered, rs.size()),
                    k.weekly, k.inactive, computers.getOrDefault(c.id(), 0), rooms.getOrDefault(c.id(), 0), pass, status, attention, live));
            if (k.weekly != null) weekly.put(c.id(), k.weekly);
            byScope.put(c.id(), rs.size());
        }

        // ---- programmes
        Map<UUID, FacultyRef> faculties = s.faculties().stream().collect(Collectors.toMap(FacultyRef::id, Function.identity(), (a, b) -> a));
        Map<UUID, List<StudentRow>> byProgramme = students.stream().filter(r -> r.programmeId() != null).collect(Collectors.groupingBy(StudentRow::programmeId));
        List<Programme> programmes = new ArrayList<>();
        Map<UUID, Integer> facultyStudents = new LinkedHashMap<>();
        Map<UUID, int[]> passByFaculty = new HashMap<>();
        for (ProgrammeRef p : s.programmes()) {
            List<StudentRow> rs = byProgramme.getOrDefault(p.id(), List.of());
            Counts k = counts(rs, anyRegistered);
            FacultyRef f = p.facultyId() == null ? null : faculties.get(p.facultyId());
            programmes.add(new Programme(p.id(), p.code(), p.name(), f == null ? null : new Ref(f.id(), f.name()), rs.size(), k.registered, k.paid,
                    pct(k.paid, rs.size()), k.weekly, rate(passByProgramme.get(p.id()))));
            if (f != null) {
                facultyStudents.merge(f.id(), rs.size(), Integer::sum);
                int[] pp = passByProgramme.get(p.id());
                if (pp != null) {
                    int[] fp = passByFaculty.computeIfAbsent(f.id(), x -> new int[2]);
                    fp[0] += pp[0];
                    fp[1] += pp[1];
                }
            }
        }

        // ---- courses offered this semester
        Map<UUID, CourseHome> homes = s.courseHomes().stream().filter(h -> h.id() != null).collect(Collectors.toMap(CourseHome::id, Function.identity(), (a, b) -> a));
        Map<UUID, UUID> facultyOfDepartment = new HashMap<>();
        for (DepartmentRef d : s.departments()) facultyOfDepartment.put(d.id(), d.facultyId());
        Map<UUID, CourseReadiness> ready = new HashMap<>();
        for (CourseReadiness r : s.readiness()) if (r.courseId() != null) ready.put(r.courseId(), r);
        Map<UUID, OverviewSheet> sheets = new HashMap<>();
        for (OverviewSheet sh : n(s.results().sheets())) if (sh.courseId() != null) sheets.put(sh.courseId(), sh);
        Map<UUID, StudentRow> studentById = students.stream().collect(Collectors.toMap(StudentRow::studentId, Function.identity(), (a, b) -> a));
        Set<UUID> lecturers = new HashSet<>();
        List<Course> courses = new ArrayList<>();
        int semesterNumber = sem == null ? 0 : sem.number();
        for (TaughtCourse t : s.teaching()) {
            CourseRef c = t.course();
            if (c == null || (c.semester() != semesterNumber && !courseStudents.containsKey(c.id()))) continue;
            if (t.lecturerId() != null) lecturers.add(t.lecturerId());
            CourseHome home = homes.get(c.id());
            UUID dept = home == null ? null : home.departmentId();
            UUID hodId = dept == null ? null : s.hodByDepartment().get(dept);
            List<Week> weeks = new ArrayList<>();
            CourseReadiness cr = ready.get(c.id());
            for (WeekReadiness w : cr == null || cr.weeks() == null ? List.<WeekReadiness>of() : cr.weeks()) {
                weeks.add(new Week(w.number(), w.title(), w.opensOn(), w.opensOn() == null || !w.opensOn().isAfter(today), w.items()));
            }
            weeks.sort(Comparator.comparingInt(Week::number));
            List<Week> opened = weeks.stream().filter(Week::opened).toList();
            Week lastContent = null;
            for (Week w : opened) if (w.items() > 0) lastContent = w;
            boolean thisWeek = !opened.isEmpty() && opened.get(opened.size() - 1).items() > 0;
            List<Week> lastTwo = opened.subList(Math.max(0, opened.size() - 2), opened.size());
            boolean noContent = opened.isEmpty() ? week >= 3 : lastTwo.stream().allMatch(w -> w.items() == 0) && (lastTwo.size() == 2 || week >= 3);
            boolean full = !opened.isEmpty() && opened.stream().allMatch(w -> w.items() > 0);
            List<LiveClass> lcs = classesByCourse.getOrDefault(c.id(), List.of());
            int held = (int) lcs.stream().filter(l -> l.endsAt() != null && !l.endsAt().isAfter(s.now())).count();
            boolean liveWeek = lcs.stream().anyMatch(l -> l.startsAt() != null && !l.startsAt().isBefore(monday) && l.startsAt().isBefore(nextMonday));
            Map<UUID, int[]> cl = courseLive.getOrDefault(c.id(), Map.of());
            int[] liveAll = sum(cl.values());
            Set<UUID> cs = courseStudents.getOrDefault(c.id(), Set.of());
            Map<UUID, Instant> act = courseActivity.getOrDefault(c.id(), Map.of());
            Map<UUID, List<UUID>> csByCentre = new HashMap<>();
            for (UUID st : cs) {
                StudentRow row = studentById.get(st);
                UUID centre = row == null ? null : row.centreId();
                if (centre != null) csByCentre.computeIfAbsent(centre, k -> new ArrayList<>()).add(st);
            }
            List<CourseCentre> perCentre = new ArrayList<>();
            for (Map.Entry<UUID, List<UUID>> e : csByCentre.entrySet()) {
                long activeHere = e.getValue().stream().filter(st -> act.containsKey(st) && act.get(st).isAfter(weekAgo)).count();
                int[] lh = sum(e.getValue().stream().map(cl::get).filter(Objects::nonNull).toList());
                perCentre.add(new CourseCentre(e.getKey(), centreNames.get(e.getKey()), e.getValue().size(), pct(activeHere, e.getValue().size()), pct(lh[0], lh[1])));
            }
            perCentre.sort(Comparator.comparing(CourseCentre::students).reversed().thenComparing(x -> x.name() == null ? "" : x.name()));
            OverviewSheet sh = sheets.get(c.id());
            courses.add(new Course(c.id(), c.code(), c.title(), c.level(), c.units(), dept, dept == null ? null : facultyOfDepartment.get(dept),
                    ref(t.lecturerId(), s), (t.facilitatorIds() == null ? List.<UUID>of() : t.facilitatorIds()).stream().map(f -> ref(f, s)).toList(),
                    ref(hodId, s), cs.size(), weeks, lastContent, thisWeek, noContent, full, held, lcs.size(), week, liveWeek,
                    pct(liveAll[0], liveAll[1]), sh == null ? "NONE" : sh.status(), sh == null ? null : sh.stepKind(), rate(passByCourse.get(c.id())), perCentre));
        }
        courses.sort(Comparator.comparing(Course::code, Comparator.nullsLast(String::compareTo)));

        // ---- the university
        Counts all = counts(students, anyRegistered);
        ReadinessCounts rc = new ReadinessCounts(courses.size(), (int) courses.stream().filter(Course::contentThisWeek).count(),
                (int) courses.stream().filter(Course::liveThisWeek).count(), (int) courses.stream().filter(Course::noContent2Weeks).count(),
                (int) courses.stream().filter(c -> !c.liveThisWeek()).count(), (int) courses.stream().filter(c -> !"NONE".equals(c.resultsStatus()) && !"PUBLISHED".equals(c.resultsStatus())).count(),
                (int) courses.stream().filter(c -> c.lecturer() == null).count());
        int withOpened = (int) courses.stream().filter(c -> c.weeks().stream().anyMatch(Week::opened)).count();
        Integer fullPct = pct(courses.stream().filter(Course::fullContent).count(), withOpened);
        List<FacultyCount> byFaculty = facultyStudents.entrySet().stream().map(e -> new FacultyCount(e.getKey(), faculties.get(e.getKey()).name(), e.getValue()))
                .sorted(Comparator.comparingInt(FacultyCount::students).reversed()).toList();
        ResultsInfo results = results(s, passAll, passByFaculty, faculties, programmes);
        SemesterInfo si = sem == null ? null : new SemesterInfo(sem.id(), sem.sessionId(), sem.sessionName(), sem.number(), label(sem), sem.startsOn(), sem.endsOn(), week,
                sem.registration() == null ? null : sem.registration().opensOn(), sem.registration() == null ? null : sem.registration().closesOn());
        University u = new University(si, students.size(), all.registered, all.paid, all.weekly, all.inactive, s.inactiveDays(), s.weeklyActiveTarget(),
                s.centres().size(), rc, results, byFaculty, lecturers.isEmpty() ? null : lecturers.size(),
                lecturers.isEmpty() ? null : (int) Math.round(students.size() / (double) lecturers.size()), fullPct);
        if (all.weekly != null) weekly.put(Snapshot.ALL, all.weekly);
        byScope.put(Snapshot.ALL, students.size());
        return new Snapshot(u, students, centres, programmes, courses, weekly, byScope);
    }

    static ResultsInfo results(Sources s, int[] passAll, Map<UUID, int[]> passByFaculty, Map<UUID, FacultyRef> faculties, List<Programme> programmes) {
        ResultsOverview r = s.results();
        List<OverviewSheet> sh = n(r.sheets());
        int published = (int) sh.stream().filter(x -> "PUBLISHED".equals(x.status())).count();
        int inChain = (int) sh.stream().filter(x -> "SUBMITTED".equals(x.status())).count();
        int withLecturer = (int) sh.stream().filter(x -> "DRAFT".equals(x.status()) || "RETURNED".equals(x.status())).count();
        List<StepCount> chain = new ArrayList<>();
        chain.add(new StepCount("LECTURER", "With lecturers", withLecturer, "courses"));
        Map<String, List<OverviewSheet>> atStep = sh.stream().filter(x -> "SUBMITTED".equals(x.status()) && x.stepKind() != null)
                .collect(Collectors.groupingBy(OverviewSheet::stepKind));
        for (String kind : List.of("HOD", "FACULTY_BOARD", "DIRECTOR", "SENATE")) {
            List<OverviewSheet> l = atStep.getOrDefault(kind, List.of());
            if (kind.equals("FACULTY_BOARD")) {
                chain.add(new StepCount(kind, "With faculty boards", (int) l.stream().map(OverviewSheet::facultyId).filter(Objects::nonNull).distinct().count(), "faculties"));
            } else {
                chain.add(new StepCount(kind, switch (kind) {
                    case "HOD" -> "With HODs";
                    case "DIRECTOR" -> "With the ODeL director";
                    default -> "With Senate";
                }, l.size(), "courses"));
            }
        }
        int facultiesWaiting = (int) sh.stream().filter(x -> "SUBMITTED".equals(x.status())).map(OverviewSheet::facultyId).filter(Objects::nonNull).distinct().count();
        List<Rate> byFaculty = passByFaculty.entrySet().stream().map(e -> new Rate(e.getKey(), faculties.get(e.getKey()).name(), rate(e.getValue())))
                .sorted(Comparator.comparing(Rate::name)).toList();
        List<Rate> byProgramme = programmes.stream().filter(p -> p.passRate() != null).map(p -> new Rate(p.id(), p.name(), p.passRate()))
                .sorted(Comparator.comparing(Rate::name)).toList();
        String semLabel = r.sessionName() == null || r.semesterNumber() == null ? null : r.sessionName() + " · " + ordinal(r.semesterNumber()) + " semester";
        return new ResultsInfo(r.semesterId(), semLabel, pct(passAll[1], passAll[0]), sh.size(), published, inChain, withLecturer, chain, facultiesWaiting,
                inChain, byFaculty, byProgramme);
    }

    record Counts(int registered, int paid, Integer weekly, int inactive) {}

    /** Weekly active counts registered students (all students while nobody in the university has registered yet). */
    static Counts counts(List<StudentRow> rs, boolean anyRegistered) {
        int registered = 0, paid = 0, inactive = 0, base = 0, active = 0;
        for (StudentRow r : rs) {
            if (r.registered()) registered++;
            if (r.feePaid()) paid++;
            if (r.inactive()) inactive++;
            if (!anyRegistered || r.registered()) {
                base++;
                if (r.activeWeek()) active++;
            }
        }
        return new Counts(registered, paid, pct(active, base), inactive);
    }

    static Ref ref(UUID id, Sources s) {
        return id == null ? null : new Ref(id, s.staffNames().getOrDefault(id, "Staff member"));
    }

    static void add(Map<UUID, int[]> m, UUID key, Outcome o) {
        if (key == null) return;
        int[] c = m.computeIfAbsent(key, k -> new int[2]);
        c[0] += o.graded();
        c[1] += o.passed();
    }

    /** [graded, passed] → pass rate. */
    static Integer rate(int[] c) {
        return c == null ? null : pct(c[1], c[0]);
    }

    static int[] sum(Collection<int[]> l) {
        int[] t = new int[2];
        for (int[] x : l) {
            t[0] += x[0];
            t[1] += x[1];
        }
        return t;
    }

    static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    static <T> List<T> n(List<T> l) {
        return l == null ? List.of() : l;
    }

    public static String ordinal(int n) {
        return switch (n) {
            case 1 -> "1st";
            case 2 -> "2nd";
            case 3 -> "3rd";
            default -> n + "th";
        };
    }

    public static String label(SemesterItem s) {
        return s.sessionName() + " · " + ordinal(s.number()) + " semester";
    }

    /** Suspended students and graduates (B11) are left out of the dashboards: they are not studying this semester. */
    private static boolean isCurrentStudent(StudentRef student) {
        return !"SUSPENDED".equals(student.status()) && !"GRADUATED".equals(student.status());
    }
}
