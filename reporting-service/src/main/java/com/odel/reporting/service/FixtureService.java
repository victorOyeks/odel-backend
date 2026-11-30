package com.odel.reporting.service;

import com.odel.reporting.dto.PeerDtos.*;
import com.odel.reporting.dto.ViewDtos.FixtureIn;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.repository.StoreRepository;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

/**
 * Dev only: fills the current university's store with a synthetic programme (by default 3,500 students, 28 centres, 12 programmes,
 * 194 courses) worked out by the real {@link Aggregator}, so the dashboards' speed can be measured at full size. Deterministic.
 */
@Service
public class FixtureService {
    private final StoreRepository store;
    private final Clock clock;

    public FixtureService(StoreRepository store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public record Made(Instant computedAt, long durationMs, int students) {}

    public Made fill(FixtureIn in) {
        long t0 = System.currentTimeMillis();
        Instant now = clock.instant();
        Sources s = sources(now, in == null || in.students() == null ? 3500 : in.students(), in == null || in.centres() == null ? 28 : in.centres(),
                in == null || in.programmes() == null ? 12 : in.programmes(), in == null || in.courses() == null ? 194 : in.courses(), 7L);
        UUID run = store.startRun("DEV", "Fixture", now);
        Snapshot snap = Aggregator.compute(s);
        store.replace(snap, now, now);
        long ms = System.currentTimeMillis() - t0;
        store.finishRun(run, "DONE", clock.instant(), ms, snap.students().size(), "Synthetic fixture");
        return new Made(now, ms, snap.students().size());
    }

    /** A synthetic university: students spread over centres and programmes, most registered and paid, activity over the last month. */
    public static Sources sources(Instant now, int nStudents, int nCentres, int nProgrammes, int nCourses, long seed) {
        Random rnd = new Random(seed);
        LocalDate today = LocalDate.ofInstant(now, Aggregator.LAGOS);
        UUID sessionId = new UUID(seed, 1);
        SemesterItem sem = new SemesterItem(new UUID(seed, 2), sessionId, "2026/2027", "CURRENT", 1, "First semester", "2026/2027 · 1st semester",
                today.minusWeeks(5), today.plusWeeks(7), new Window(today.minusWeeks(6), today.minusWeeks(3), today.minusWeeks(2)));
        UUID faculty = new UUID(seed, 3), dept = new UUID(seed, 4);
        List<CentreRef> centres = new ArrayList<>();
        for (int i = 0; i < nCentres; i++) centres.add(new CentreRef(new UUID(seed, 100 + i), "C" + i, "Centre " + (i + 1), null));
        List<ProgrammeRef> programmes = new ArrayList<>();
        for (int i = 0; i < nProgrammes; i++) programmes.add(new ProgrammeRef(new UUID(seed, 200 + i), "P" + i, "Programme " + (i + 1), List.of(100, 200, 300, 400), dept, "Department", faculty));
        List<TaughtCourse> teaching = new ArrayList<>();
        List<CourseReadiness> readiness = new ArrayList<>();
        List<LiveClass> classes = new ArrayList<>();
        List<CourseHome> homes = new ArrayList<>();
        Map<UUID, String> names = new HashMap<>();
        for (int i = 0; i < nCourses; i++) {
            UUID c = new UUID(seed, 1000 + i), lecturer = new UUID(seed, 5000 + i % 90);
            names.put(lecturer, "Lecturer " + (i % 90 + 1));
            teaching.add(new TaughtCourse(new CourseRef(c, "CRS " + (100 + i), "Course " + (i + 1), 3, 100 * (1 + i % 4), 1), i % 50 == 0 ? null : lecturer, List.of(), null));
            homes.add(new CourseHome(c, "CRS " + (100 + i), dept, List.of(programmes.get(i % nProgrammes).id())));
            List<WeekReadiness> weeks = new ArrayList<>();
            for (int w = 1; w <= 12; w++) weeks.add(new WeekReadiness(w, "Week " + w, sem.startsOn().plusWeeks(w - 1), i % 20 == 0 && w >= 4 ? 0 : rnd.nextInt(5)));
            readiness.add(new CourseReadiness(c, new UUID(seed, 9000 + i), weeks));
            for (int w = 0; w < 6; w++) {
                Instant start = sem.startsOn().plusWeeks(w).plusDays(3).atTime(18, 0).atZone(Aggregator.LAGOS).toInstant();
                classes.add(new LiveClass(new UUID(seed * 31 + i, w), c, start, start.plusSeconds(3600), i % 7 == 0 && w == 5, true));
            }
        }
        List<StudentRef> roster = new ArrayList<>();
        List<RegistrationRow> regs = new ArrayList<>();
        Set<UUID> paid = new HashSet<>();
        Map<UUID, Instant> signIns = new HashMap<>();
        List<ContentActivity> content = new ArrayList<>();
        List<LiveAttendance> live = new ArrayList<>();
        for (int i = 0; i < nStudents; i++) {
            UUID id = new UUID(seed + 1, i);
            CentreRef c = centres.get(i % nCentres);
            ProgrammeRef p = programmes.get(i % nProgrammes);
            roster.add(new StudentRef(id, new UUID(seed + 2, i), String.format("WU/ODL/24/%04d", i), "Student " + i, "Student", null, p.id(), p.code(), p.name(),
                    100 * (1 + i % 4), c.id(), c.code(), c.name(), "ACTIVE"));
            if (rnd.nextInt(100) < 90) {
                List<UUID> cs = new ArrayList<>();
                for (int k = 0; k < 7; k++) cs.add(teaching.get((i + k * 13) % nCourses).course().id());
                regs.add(new RegistrationRow(id, c.id(), 7, 18, cs));
                if (rnd.nextInt(100) < 94) paid.add(id);
                for (UUID course : cs) {
                    if (rnd.nextInt(100) < 70) content.add(new ContentActivity(id, course, now.minusSeconds(rnd.nextInt(30 * 86400))));
                    live.add(new LiveAttendance(id, course, rnd.nextInt(5), 5, now.minusSeconds(rnd.nextInt(20 * 86400))));
                }
            }
            if (rnd.nextInt(100) < 85) signIns.put(id, now.minusSeconds(rnd.nextInt(25 * 86400)));
        }
        Map<UUID, UUID> coordinators = new HashMap<>();
        for (int i = 0; i < nCentres; i++) {
            if (i % 9 == 4) continue;
            UUID u = new UUID(seed, 7000 + i);
            coordinators.put(centres.get(i).id(), u);
            names.put(u, "Coordinator " + (i + 1));
        }
        List<CbtCentre> cbt = centres.stream().map(c -> new CbtCentre(c.id(), c.code(), c.name(), true, List.of(new CbtRoom(UUID.randomUUID(), "CBT Room 1", 30, 30),
                new CbtRoom(UUID.randomUUID(), "CBT Room 2", 30, 30)))).toList();
        List<Outcome> outcomes = new ArrayList<>();
        List<OverviewSheet> sheets = new ArrayList<>();
        for (int i = 0; i < nCourses; i++) {
            UUID c = teaching.get(i).course().id();
            sheets.add(new OverviewSheet(c, "CRS " + (100 + i), dept, faculty, i % 10 == 0 ? "SUBMITTED" : "PUBLISHED", i % 10 == 0 ? "HOD" : null));
            if (i % 10 != 0) {
                for (int k = 0; k < 3; k++) {
                    int graded = 10 + rnd.nextInt(20);
                    outcomes.add(new Outcome(centres.get((i + k) % nCentres).id(), programmes.get(i % nProgrammes).id(), c, graded, graded * (55 + rnd.nextInt(40)) / 100));
                }
            }
        }
        return new Sources(now, 14, 65, sem, List.of(sem), roster, regs, paid, signIns, content, readiness, classes, live, List.of(), programmes, centres,
                List.of(new DepartmentRef(dept, "Department", "DEP", faculty)), List.of(new FacultyRef(faculty, "Faculty of Science", "SCI")), homes, teaching,
                coordinators, names, Map.of(dept, new UUID(seed, 8000)), cbt, new ResultsOverview(new UUID(seed, 9), "2025/2026", 2, sheets, outcomes), Map.of(), true);
    }
}
