package com.odel.reporting.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What one refresh works out for a university, saved as the reporting store: the totals (university_snapshot), a row per student,
 * centre, programme and course, this week's weekly-active point per scope (the university is {@link #ALL}) and the semester's totals.
 * The JSON-kept parts are these records as they are.
 */
public record Snapshot(University university, List<StudentRow> students, List<Centre> centres, List<Programme> programmes, List<Course> courses,
                       Map<UUID, Integer> weeklyActive, Map<UUID, Integer> studentsByScope) {
    public static final UUID ALL = new UUID(0, 0);

    public record Ref(UUID id, String name) {}

    public record SemesterInfo(UUID id, UUID sessionId, String sessionName, int number, String label, LocalDate startsOn, LocalDate endsOn, int week,
                               LocalDate registrationOpensOn, LocalDate registrationClosesOn) {}

    public record LiveThisWeek(UUID classId, UUID courseId, String courseCode, Instant startsAt, int students) {}

    public record Centre(UUID id, String code, String name, Ref coordinator, int students, int registered, int feePaid, Integer feePaidPercent,
                         Integer registeredPercent, Integer weeklyActivePercent, int inactive, int computers, int rooms, Integer passRate, String status,
                         boolean needsAttention, List<LiveThisWeek> liveThisWeek) {}

    public record Programme(UUID id, String code, String name, Ref faculty, int students, int registered, int feePaid, Integer feePaidPercent,
                            Integer weeklyActivePercent, Integer passRate) {}

    public record Week(int number, String title, LocalDate opensOn, boolean opened, int items) {}

    public record CourseCentre(UUID centreId, String name, int students, Integer weeklyActivePercent, Integer liveAttendancePercent) {}

    public record Course(UUID id, String code, String title, int level, int units, UUID departmentId, UUID facultyId, Ref lecturer, List<Ref> facilitators,
                         Ref hod, int students, List<Week> weeks, Week lastContent, boolean contentThisWeek, boolean noContent2Weeks, boolean fullContent,
                         int liveHeld, int liveScheduled, int liveWeeks, boolean liveThisWeek, Integer liveAttendancePercent, String resultsStatus,
                         String resultsStep, Integer passRate, List<CourseCentre> byCentre) {}

    public record ReadinessCounts(int total, int contentThisWeek, int liveThisWeek, int noContent2Weeks, int noLiveThisWeek, int resultsPending,
                                  int noLecturer) {}

    public record StepCount(String kind, String label, int count, String unit) {}

    public record Rate(UUID id, String name, Integer passRate) {}

    public record ResultsInfo(UUID semesterId, String semesterLabel, Integer passRate, int sheets, int published, int inChain, int draft,
                              List<StepCount> chain, int facultiesWaiting, int coursesWaiting, List<Rate> byFaculty, List<Rate> byProgramme) {}

    public record FacultyCount(UUID id, String name, int students) {}

    public record University(SemesterInfo semester, int students, int registered, int feePaid, Integer weeklyActivePercent, int inactive,
                             int inactiveDays, int weeklyActiveTarget, int centreCount, ReadinessCounts readiness, ResultsInfo results,
                             List<FacultyCount> byFaculty, Integer lecturers, Integer studentsPerLecturer, Integer fullContentPercent) {}
}
