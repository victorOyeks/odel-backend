package com.odel.reporting.dto;

import com.odel.reporting.entity.Snapshot.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What /api/v1/reporting/** answers (docs/api-b7-reporting.md). Null fields are left out of the JSON. */
public final class ViewDtos {
    private ViewDtos() {}

    /** The list a number opens, with its filter. */
    public record Open(String list, Map<String, String> query) {}

    public record Stat(Integer value, Integer percent, Integer change, String changeLabel, Integer other, String otherLabel, String label, String hint,
                       String unit, Integer target, String targetLabel, String semesterLabel, Integer programme, Integer days, Open open, Open openOther) {
        public static Stat of(Integer value, Open open) {
            return new Stat(value, null, null, null, null, null, null, null, null, null, null, null, null, null, open, null);
        }
    }

    public record SemesterView(UUID id, String label, int week, LocalDate startsOn, LocalDate endsOn) {}

    public record CentreBrief(UUID id, String code, String name) {}

    public record CentreList(List<CentreBrief> items) {}

    // ---- CD-01
    public record LiveRow(UUID classId, UUID courseId, String courseCode, Instant startsAt, String label, int students) {}

    public record CentreNewSession(int imported, LocalDate registrationOpensOn, LocalDate registrationClosesOn, int rooms, int computers) {}

    public record CoordinatorDashboard(CentreBrief centre, SemesterView semester, String state, Map<String, Stat> cards, Stat inactive, List<LiveRow> liveClassesThisWeek,
                                       CentreNewSession newSession, Instant computedAt, String computedAtLabel) {}

    // ---- students
    public record ProgrammeBrief(UUID id, String code, String name) {}

    public record StudentItem(UUID studentId, String matricNumber, String fullName, ProgrammeBrief programme, Integer level, Ref centre, String status,
                              boolean registered, int courseCount, int units, String fee, Instant lastActiveAt, String lastActiveLabel, boolean inactive,
                              int daysInactive, Integer attendancePercent) {}

    public record StudentCounts(long all, long inactive, long notPaid, long notRegistered) {}

    public record Option(String id, String label) {}

    public record StudentFilters(List<Option> programmes, List<Integer> levels) {}

    public record StudentPage(List<StudentItem> items, int page, int size, long total, String showing, StudentCounts counts, StudentFilters filters, String empty,
                              Instant computedAt, String computedAtLabel) {}

    // ---- DR-01
    public record Bar(UUID centreId, String name, Integer percent, Integer passRate) {}

    public record Bars(List<Bar> items, String label, Open open) {}

    public record TrendPoint(int week, Integer percent) {}

    public record Trend(List<TrendPoint> points, Integer weeks) {}

    public record ReadinessRow(String key, String label, int count, int total, Open open) {}

    public record ReadinessView(int total, int contentThisWeek, int liveThisWeek, int noContent2Weeks, List<ReadinessRow> rows) {}

    public record Chain(String semesterLabel, List<StepCount> steps) {}

    public record NewSessionRow(UUID centreId, String name, int imported, int paid, int registered) {}

    public record NewSessionWide(List<NewSessionRow> items, LocalDate registrationOpensOn, LocalDate registrationClosesOn) {}

    public record DirectorDashboard(SemesterView semester, String state, int centreCount, Map<String, Stat> cards, Bars activeByCentre, Trend trend,
                                    ReadinessView readiness, Chain resultsChain, Bars passRateLowest, NewSessionWide newSession, Instant computedAt,
                                    String computedAtLabel) {}

    // ---- DR-06 / DR-02
    public record CentreItem(UUID id, String code, String name, Ref coordinator, String coordinatorLabel, int students, int registered, int feePaid,
                             Integer feePaidPercent, Integer weeklyActivePercent, int inactive, int computers, int rooms, Integer passRate, String status,
                             String statusLabel, boolean needsAttention) {}

    public record CentreCounts(int all, int needsAttention) {}

    public record CentrePage(List<CentreItem> items, CentreCounts counts, int page, int size, long total, Instant computedAt, String computedAtLabel) {}

    public record CentreTrend(List<TrendPoint> centre, List<TrendPoint> all) {}

    public record CentreDetail(CentreItem centre, Map<String, Stat> cards, CentreTrend trend, Instant computedAt, String computedAtLabel) {}

    public record CentreCourse(UUID courseId, String code, String title, Ref lecturer, List<Ref> facilitators, int studentsHere, Integer weeklyActivePercent,
                               Integer liveAttendancePercent) {}

    public record CentreCoursePage(List<CentreCourse> items, int page, int size, long total, Instant computedAt, String computedAtLabel) {}

    // ---- DR-03
    public record WeekRef(int week, LocalDate opensOn, String label) {}

    public record ResultsState(String status, String step, String label) {}

    public record CourseItem(UUID courseId, String code, String title, Ref lecturer, Ref hod, WeekRef lastContent, boolean contentThisWeek, boolean noContent2Weeks,
                             int liveHeld, int liveWeeks, String liveLabel, boolean liveThisWeek, int students, ResultsState results, String messageTo) {}

    public record CourseCounts(int all, int noContent, int noLiveThisWeek, int resultsPending, int noLecturer, int contentThisWeek, int liveThisWeek) {}

    public record CoursePage(List<CourseItem> items, CourseCounts counts, String resultsSemesterLabel, int page, int size, long total, Instant computedAt,
                             String computedAtLabel) {}

    public record LiveSummary(int held, int scheduled, Integer attendancePercent) {}

    public record CourseDetail(CourseItem course, List<Week> weeks, LiveSummary live, List<CourseCentre> byCentre, Integer passRate, Instant computedAt,
                               String computedAtLabel) {}

    // ---- DR-08
    public record ProgrammeItem(UUID id, String code, String name, Ref faculty, int students, Integer feePaidPercent, Integer weeklyActivePercent, Integer passRate) {}

    public record ProgrammePage(List<ProgrammeItem> items, int page, int size, long total, Instant computedAt, String computedAtLabel) {}

    // ---- MG-01 / MG-05
    public record Indicator(String key, String label, String thisSession, String lastSession, String note) {}

    public record ManagementOverview(SemesterView semester, String sessionLabel, Map<String, Stat> cards, List<FacultyCount> byFaculty, Trend trend,
                                     List<Indicator> indicators, Instant computedAt, String computedAtLabel) {}

    public record Publication(int total, int published, int inChain, int draft) {}

    public record ResultsView(String semesterLabel, Integer passRate, List<Rate> byFaculty, List<Rate> byProgramme, Publication publication, Instant computedAt,
                              String computedAtLabel) {}

    // ---- status / settings
    public record RunView(String trigger, Instant startedAt, Instant finishedAt, Long durationMs, String status, String message) {}

    public record Status(Instant computedAt, String computedAtLabel, boolean running, RunView lastRun, Instant nextRunAt, String nightlyAt, boolean canRefresh,
                         Instant refreshAvailableAt) {}

    public record Started(String status) {}

    public record SettingsView(Integer inactiveDays, Integer weeklyActiveTarget) {}

    // ---- reports
    public record ReportType(String type, String label, List<String> groupBy, List<String> filters) {}

    public record ReportTypes(List<ReportType> items) {}

    public record Column(String key, String label) {}

    public record ReportPreview(String type, String title, List<Column> columns, List<List<Object>> rows, List<Object> totals, int rowCount, boolean truncated,
                                Instant computedAt, String computedAtLabel) {}

    // ---- internal (centre-service)
    public record ActivityItem(UUID studentId, Instant lastActiveAt, boolean inactive, int daysInactive, Integer attendancePercent) {}

    public record ActivityList(List<ActivityItem> items, Instant computedAt) {}

    public record CentreActivity(int students, int inactive, Integer weeklyActivePercent, Instant computedAt) {}

    // ---- dev
    public record DevRefreshIn(Boolean nightly, Instant at) {}

    public record DevRefreshed(Instant computedAt, long durationMs, int students) {}

    public record FixtureIn(Integer students, Integer centres, Integer programmes, Integer courses) {}
}
