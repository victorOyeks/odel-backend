package com.odel.results.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Responses: the audit trail (RS-14), earlier results import, and the internal API for B7/B8. */
public final class MiscDtos {
    private MiscDtos() {}

    public record Actor(UUID id, String name, String role) {}

    public record AuditItem(Instant at, String label, String action, String actionLabel, Actor actor, String course, String summary, Object old,
                            @com.fasterxml.jackson.annotation.JsonProperty("new") Object next) {}

    public record Option(String id, String label) {}

    public record Filters(List<Option> courses, List<Option> people, List<Option> actions) {}

    public record AuditPage(List<AuditItem> items, int page, int size, long total, Filters filters) {}

    public record HistoryRowIn(String matricNumber, String session, Integer semester, String courseCode, String courseTitle, Integer units, String grade,
                               Integer point, Integer total) {}

    public record HistoryIn(String key, String fileName, List<HistoryRowIn> rows) {}

    public record Problem(int row, String message) {}

    public record HistoryResult(int added, int replaced, List<Problem> problems) {}

    // ---- internal
    public record TermBrief(UUID semesterId, String label, BigDecimal gpa, BigDecimal cgpa, String standing, String status) {}

    public record CourseBrief(String courseCode, UUID semesterId, Integer total, String grade, Integer point) {}

    public record StudentResults(UUID studentId, List<TermBrief> terms, BigDecimal cgpa, List<String> carryOvers, List<CourseBrief> courses) {}

    public record SheetBrief(UUID id, String status) {}

    public record CourseRow(UUID studentId, String matricNumber, BigDecimal ca, BigDecimal exam, Integer total, String grade, Integer point) {}

    public record CourseResults(SheetBrief sheet, List<CourseRow> rows) {}

    public record CentreResults(int students, int published, Integer passRate, int probation, BigDecimal averageGpa) {}

    public record CaItem(UUID studentId, BigDecimal score) {}

    public record CaIn(UUID courseId, UUID semesterId, String source, List<CaItem> items) {}

    public record CaApplied(int applied, int skipped) {}

    public record ScoresExist(boolean exist, int sheets) {}

    public record PortalIn(List<String> unknownCourses) {}

    public record JobsIn(Instant now) {}

    public record JobsRun(int published, int retried, Map<String, Object> extra) {}

    /** reporting-service (B7): where each course's sheet stands, and pass counts of published sheets per centre × programme × course. */
    public record OverviewSheet(UUID courseId, String courseCode, UUID departmentId, UUID facultyId, String status, String stepKind) {}

    public record Outcome(UUID centreId, UUID programmeId, UUID courseId, int graded, int passed) {}

    public record Overview(UUID semesterId, String sessionName, Integer semesterNumber, List<OverviewSheet> sheets, List<Outcome> outcomes) {}
}
