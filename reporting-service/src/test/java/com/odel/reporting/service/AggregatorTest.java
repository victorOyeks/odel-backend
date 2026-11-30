package com.odel.reporting.service;

import com.odel.reporting.dto.PeerDtos.*;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.entity.StudentRow;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** The store's definitions (docs/api-b7-reporting.md "Words"): activity, inactivity, weekly active, attendance, readiness, pass rate, the chain. */
class AggregatorTest {
    // Tue 9 Feb 2027, 10:00 Lagos; the semester started Mon 4 Jan (week 6).
    final Instant now = ZonedDateTime.of(2027, 2, 9, 10, 0, 0, 0, Aggregator.LAGOS).toInstant();
    final LocalDate today = LocalDate.of(2027, 2, 9);
    final SemesterItem sem = new SemesterItem(UUID.randomUUID(), UUID.randomUUID(), "2026/2027", "CURRENT", 1, "First", "2026/2027 · 1st semester",
            LocalDate.of(2027, 1, 4), LocalDate.of(2027, 4, 30), new Window(LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 15), null));
    final UUID akure = UUID.randomUUID(), lagos = UUID.randomUUID(), bsc = UUID.randomUUID(), science = UUID.randomUUID(), dept = UUID.randomUUID();
    final UUID csc201 = UUID.randomUUID(), mth211 = UUID.randomUUID(), bello = UUID.randomUUID(), ade = UUID.randomUUID(), hod = UUID.randomUUID();
    final UUID adeola = UUID.randomUUID(), chidi = UUID.randomUUID(), emeka = UUID.randomUUID(), ngozi = UUID.randomUUID(), suspended = UUID.randomUUID();

    StudentRef st(UUID id, String name, UUID centre, String status) {
        return new StudentRef(id, UUID.randomUUID(), "WU/ODL/24/" + name.length(), name, name, null, bsc, "BSC", "B.Sc. Computer Science", 200, centre, "C",
                centre.equals(akure) ? "Akure Study Centre" : "Lagos (Ikeja)", status);
    }

    Instant daysAgo(int d) {
        return now.minus(Duration.ofDays(d));
    }

    Sources sources(Map<UUID, Boolean> previous, boolean nightly, List<CheckIn> checkIns) {
        List<StudentRef> roster = List.of(st(adeola, "Adeola Okafor", akure, "ACTIVE"), st(chidi, "Chidi Nwosu", akure, "ACTIVE"),
                st(emeka, "Emeka Obi", lagos, "ACTIVE"), st(ngozi, "Ngozi Eze", akure, "INVITED"), st(suspended, "Gone", akure, "SUSPENDED"));
        List<RegistrationRow> regs = List.of(new RegistrationRow(adeola, akure, 2, 6, List.of(csc201, mth211)), new RegistrationRow(chidi, akure, 1, 3, List.of(csc201)),
                new RegistrationRow(emeka, lagos, 1, 3, List.of(csc201)));
        Map<UUID, Instant> signIns = new HashMap<>(Map.of(adeola, daysAgo(1), chidi, daysAgo(20), emeka, daysAgo(16)));
        List<ContentActivity> content = List.of(new ContentActivity(emeka, csc201, daysAgo(3)), new ContentActivity(adeola, csc201, daysAgo(2)));
        List<LiveAttendance> live = List.of(new LiveAttendance(adeola, csc201, 1, 2, daysAgo(5)), new LiveAttendance(chidi, csc201, 0, 2, null));
        // CSC 201: weeks 1-6 opened, week 6 has content. MTH 211: weeks 1-3 content, weeks 4-6 empty.
        List<WeekReadiness> csc = new ArrayList<>(), mth = new ArrayList<>();
        for (int w = 1; w <= 7; w++) {
            LocalDate opens = sem.startsOn().plusWeeks(w - 1);
            csc.add(new WeekReadiness(w, "W" + w, opens, w == 7 ? 0 : 2));
            mth.add(new WeekReadiness(w, "W" + w, opens, w <= 3 ? 1 : 0));
        }
        Instant thisThursday = LocalDate.of(2027, 2, 11).atTime(18, 0).atZone(Aggregator.LAGOS).toInstant();
        List<LiveClass> classes = List.of(new LiveClass(UUID.randomUUID(), csc201, daysAgo(7), daysAgo(7).plusSeconds(3600), false, true),
                new LiveClass(UUID.randomUUID(), csc201, daysAgo(14), daysAgo(14).plusSeconds(3600), false, true),
                new LiveClass(UUID.randomUUID(), csc201, thisThursday, thisThursday.plusSeconds(3600), false, false),
                new LiveClass(UUID.randomUUID(), mth211, thisThursday, thisThursday.plusSeconds(3600), true, false));
        List<TaughtCourse> teaching = List.of(new TaughtCourse(new CourseRef(csc201, "CSC 201", "Data Structures", 3, 200, 1), bello, List.of(), null),
                new TaughtCourse(new CourseRef(mth211, "MTH 211", "Linear Algebra I", 3, 200, 1), null, List.of(), null),
                new TaughtCourse(new CourseRef(UUID.randomUUID(), "CSC 202", "Second semester", 3, 200, 2), bello, List.of(), null));
        ResultsOverview results = new ResultsOverview(UUID.randomUUID(), "2025/2026", 2, List.of(
                new OverviewSheet(csc201, "CSC 201", dept, science, "PUBLISHED", null), new OverviewSheet(mth211, "MTH 211", dept, science, "SUBMITTED", "FACULTY_BOARD")),
                List.of(new Outcome(akure, bsc, csc201, 10, 6), new Outcome(lagos, bsc, csc201, 10, 9)));
        return new Sources(now, 14, 65, sem, List.of(sem), roster, regs, Set.of(adeola, emeka), signIns, content,
                List.of(new CourseReadiness(csc201, UUID.randomUUID(), csc), new CourseReadiness(mth211, UUID.randomUUID(), mth)), classes, live, checkIns,
                List.of(new ProgrammeRef(bsc, "BSC", "B.Sc. Computer Science", List.of(100, 200), dept, "Computer Science", science)),
                List.of(new CentreRef(akure, "AKR", "Akure Study Centre", null), new CentreRef(lagos, "LAG", "Lagos (Ikeja)", null)),
                List.of(new DepartmentRef(dept, "Computer Science", "CSC", science)), List.of(new FacultyRef(science, "Science", "SCI")),
                List.of(new CourseHome(csc201, "CSC 201", dept, List.of(bsc)), new CourseHome(mth211, "MTH 211", dept, List.of(bsc))), teaching,
                Map.of(akure, ade), Map.of(ade, "Mrs Bisi Ade", bello, "Dr Funmi Bello", hod, "Prof. Kunle Adeyemi"), Map.of(dept, hod),
                List.of(new CbtCentre(akure, "AKR", "Akure", true, List.of(new CbtRoom(UUID.randomUUID(), "CBT Room 1", 30, 30), new CbtRoom(UUID.randomUUID(), "CBT Room 2", 40, 40)))),
                results, previous, nightly);
    }

    StudentRow row(Snapshot s, UUID id) {
        return s.students().stream().filter(r -> r.studentId().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void suspendedStudentsAreLeftOut() {
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of()));
        assertThat(s.students()).hasSize(4);
        assertThat(s.university().students()).isEqualTo(4);
    }

    @Test
    void activityIsTheLatestOfSignInsContentLiveAndCheckIns() {
        Instant tutorial = daysAgo(0).minusSeconds(3600);
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of(new CheckIn(chidi, akure, UUID.randomUUID(), "TUTORIAL", "LATE", tutorial))));
        assertThat(row(s, adeola).lastActiveAt()).isEqualTo(daysAgo(1));          // sign-in beats content (2 days) and live (5 days)
        assertThat(row(s, emeka).lastActiveAt()).isEqualTo(daysAgo(3));           // content beats a 16-day-old sign-in
        assertThat(row(s, chidi).lastActiveAt()).isEqualTo(tutorial);             // a late check-in counts
        assertThat(row(s, ngozi).lastActiveAt()).isNull();
    }

    @Test
    void inactiveAfterFourteenDaysDecidedAtNight() {
        Snapshot night = Aggregator.compute(sources(Map.of(), true, List.of()));
        assertThat(row(night, chidi).inactive()).isTrue();
        assertThat(row(night, chidi).daysInactive()).isEqualTo(20);
        assertThat(row(night, adeola).inactive()).isFalse();
        // Ngozi never signed in: counted from the semester's start (4 Jan → 9 Feb = 36 days).
        assertThat(row(night, ngozi).inactive()).isTrue();
        assertThat(row(night, ngozi).daysInactive()).isEqualTo(36);
        assertThat(night.university().inactive()).isEqualTo(2);
    }

    @Test
    void aDaytimeRefreshKeepsLastNightsFlagsButClearsThemOnNewActivity() {
        // Last night: Adeola was flagged (she has since signed in), Chidi was not (he crossed 14 days during the day).
        Map<UUID, Boolean> previous = Map.of(adeola, true, chidi, false, emeka, false, ngozi, true);
        Snapshot day = Aggregator.compute(sources(previous, false, List.of()));
        assertThat(row(day, adeola).inactive()).as("new activity clears the flag at once").isFalse();
        assertThat(row(day, chidi).inactive()).as("becoming inactive waits for the night run").isFalse();
        assertThat(row(day, ngozi).inactive()).isTrue();
    }

    @Test
    void aNewSemesterHasNobodyInactive() {
        Sources s = sources(Map.of(), true, List.of());
        SemesterItem fresh = new SemesterItem(sem.id(), sem.sessionId(), "2026/2027", "CURRENT", 1, "First", "x", today.minusDays(3), today.plusDays(100), null);
        Sources s2 = new Sources(s.now(), 14, 65, fresh, List.of(fresh), s.roster(), List.of(), Set.of(), Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                s.programmes(), s.centres(), s.departments(), s.faculties(), s.courseHomes(), s.teaching(), Map.of(), Map.of(), Map.of(), List.of(), null, Map.of(), true);
        Snapshot snap = Aggregator.compute(s2);
        assertThat(snap.university().inactive()).isZero();
        assertThat(snap.university().registered()).isZero();
        assertThat(snap.university().weeklyActivePercent()).as("nobody registered: all students count").isZero();
        assertThat(snap.centres()).extracting(Snapshot.Centre::status).containsOnly("NO_DATA");
    }

    @Test
    void weeklyActiveCountsRegisteredStudentsActiveInSevenDays() {
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of()));
        // Registered: Adeola (active), Chidi (not), Emeka (active) → 67 %. Ngozi is not registered and not counted.
        assertThat(s.university().weeklyActivePercent()).isEqualTo(67);
        Snapshot.Centre ak = s.centres().stream().filter(c -> c.id().equals(akure)).findFirst().orElseThrow();
        assertThat(ak.weeklyActivePercent()).isEqualTo(50);
        assertThat(ak.status()).isEqualTo("LOW_ACTIVITY");
        assertThat(ak.students()).isEqualTo(3);
        assertThat(ak.feePaid()).isEqualTo(1);
        assertThat(ak.coordinator().name()).isEqualTo("Mrs Bisi Ade");
        assertThat(ak.computers()).isEqualTo(70);
        Snapshot.Centre lg = s.centres().stream().filter(c -> c.id().equals(lagos)).findFirst().orElseThrow();
        assertThat(lg.coordinator()).isNull();
        assertThat(lg.needsAttention()).as("no coordinator").isTrue();
        assertThat(s.weeklyActive()).containsEntry(Snapshot.ALL, 67).containsEntry(akure, 50);
    }

    @Test
    void attendanceAddsLiveClassesAndTutorials() {
        UUID tut = UUID.randomUUID();
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of(new CheckIn(adeola, akure, tut, "TUTORIAL", "PRESENT", daysAgo(3)),
                new CheckIn(adeola, akure, UUID.randomUUID(), "TUTORIAL", "ABSENT", daysAgo(10)))));
        // Live 1 of 2 + tutorials 1 of 2 → 2 of 4.
        assertThat(row(s, adeola).attendancePercent()).isEqualTo(50);
        assertThat(row(s, chidi).attendancePercent()).isEqualTo(0);
        assertThat(row(s, ngozi).attendancePercent()).isNull();
    }

    @Test
    void courseReadiness() {
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of()));
        assertThat(s.courses()).extracting(Snapshot.Course::code).as("only this semester's courses").containsExactly("CSC 201", "MTH 211");
        Snapshot.Course csc = s.courses().get(0), mth = s.courses().get(1);
        assertThat(csc.contentThisWeek()).isTrue();
        assertThat(csc.noContent2Weeks()).isFalse();
        assertThat(csc.fullContent()).isTrue();
        assertThat(csc.weeks()).filteredOn(Snapshot.Week::opened).hasSize(6);
        assertThat(csc.liveHeld()).isEqualTo(2);
        assertThat(csc.liveThisWeek()).isTrue();
        assertThat(csc.liveWeeks()).isEqualTo(6);
        assertThat(csc.students()).isEqualTo(3);
        assertThat(csc.lecturer().name()).isEqualTo("Dr Funmi Bello");
        assertThat(csc.hod().name()).isEqualTo("Prof. Kunle Adeyemi");
        assertThat(csc.liveAttendancePercent()).isEqualTo(25);
        assertThat(csc.byCentre()).extracting(Snapshot.CourseCentre::students).containsExactly(2, 1);
        assertThat(mth.noContent2Weeks()).isTrue();
        assertThat(mth.contentThisWeek()).isFalse();
        assertThat(mth.lastContent().number()).isEqualTo(3);
        assertThat(mth.liveThisWeek()).as("a cancelled class does not count").isFalse();
        assertThat(mth.lecturer()).isNull();
        assertThat(mth.resultsStatus()).isEqualTo("SUBMITTED");
        assertThat(s.university().readiness().noContent2Weeks()).isEqualTo(1);
        assertThat(s.university().readiness().noLecturer()).isEqualTo(1);
        assertThat(s.university().readiness().resultsPending()).isEqualTo(1);
    }

    @Test
    void passRatesAndTheChain() {
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of()));
        assertThat(s.university().results().passRate()).isEqualTo(75);
        assertThat(s.centres()).filteredOn(c -> c.id().equals(akure)).extracting(Snapshot.Centre::passRate).containsExactly(60);
        assertThat(s.programmes().get(0).passRate()).isEqualTo(75);
        assertThat(s.courses().get(0).passRate()).isEqualTo(75);
        assertThat(s.university().results().semesterLabel()).isEqualTo("2025/2026 · 2nd semester");
        assertThat(s.university().results().chain()).filteredOn(c -> c.kind().equals("FACULTY_BOARD")).extracting(Snapshot.StepCount::count).containsExactly(1);
        assertThat(s.university().results().facultiesWaiting()).isEqualTo(1);
        assertThat(s.university().byFaculty()).extracting(Snapshot.FacultyCount::students).containsExactly(4);
    }

    @Test
    void liveClassesThisWeekAtACentre() {
        Snapshot s = Aggregator.compute(sources(Map.of(), true, List.of()));
        Snapshot.Centre ak = s.centres().stream().filter(c -> c.id().equals(akure)).findFirst().orElseThrow();
        assertThat(ak.liveThisWeek()).hasSize(1);
        assertThat(ak.liveThisWeek().get(0).courseCode()).isEqualTo("CSC 201");
        assertThat(ak.liveThisWeek().get(0).students()).isEqualTo(2);
        assertThat(Labels.classTime(ak.liveThisWeek().get(0).startsAt())).isEqualTo("6:00 pm Thu");
    }

    @Test
    void weekOfTheSemester() {
        assertThat(Aggregator.week(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 4))).isEqualTo(1);
        assertThat(Aggregator.week(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 2, 9))).isEqualTo(6);
        assertThat(Aggregator.week(LocalDate.of(2027, 1, 4), LocalDate.of(2026, 12, 20))).isEqualTo(1);
    }

    @Test
    void threeThousandFiveHundredStudentsWorkOutFast() {
        Sources big = FixtureService.sources(now, 3500, 28, 12, 194, 7L);
        long t0 = System.nanoTime();
        Snapshot s = Aggregator.compute(big);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(s.students()).hasSize(3500);
        assertThat(s.centres()).hasSize(28);
        assertThat(s.courses()).hasSize(194);
        assertThat(s.university().weeklyActivePercent()).isBetween(1, 100);
        assertThat(ms).as("the refresh's work for 3,500 students").isLessThan(3000);
    }
}
