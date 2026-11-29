package com.odel.results.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What other services answer results-service on /internal/**. */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic-service
    public record SemesterItem(UUID id, UUID sessionId, String sessionName, String sessionStatus, int number, String name, String label,
                               LocalDate startsOn, LocalDate endsOn) {}

    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    public record TaughtCourse(CourseRef course, UUID lecturerId, List<UUID> facilitatorIds, UUID examOfficerId) {}

    public record SessionRef(UUID id, String name) {}

    public record Teaching(SessionRef session, List<TaughtCourse> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Band(String grade, int from, int to, int point, String remark) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DegreeClass(String name, BigDecimal from) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Standing(BigDecimal probationBelow, Integer withdrawAfterProbationSemesters, Boolean carryOverBeforeGraduating, List<DegreeClass> classes) {}

    /** The grading rules in force (academic-service owns them; results-service never keeps its own copy except frozen on a submitted sheet). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Rules(int version, int caWeight, int examWeight, int passMark, int scale, boolean roundTotals, List<Band> bands, Standing standing) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProgrammeRules(UUID id, String code, String name, UUID departmentId, UUID facultyId, List<Integer> levels, int finalLevel,
                                 Integer minUnitsToGraduate, boolean ownRules, Rules rules) {}

    public record DepartmentRef(UUID id, String name, String code, UUID facultyId) {}

    public record FacultyRef(UUID id, String name, String code) {}

    public record CourseHome(UUID id, String code, UUID departmentId, List<UUID> programmeIds) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GradingInForce(SessionRef session, Rules defaultRules, List<ProgrammeRules> programmes, List<DepartmentRef> departments,
                                 List<FacultyRef> faculties, List<CourseHome> courses) {}

    // ---- registration-service
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreCode, String centreName) {}

    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    public record ResultCourse(UUID studentId, UUID courseId, String courseCode, String courseTitle, int units, int semester, boolean failed) {}

    public record FromResults(String fromSession, List<ResultCourse> items) {}

    public record FromResultsDone(int opened, int cleared) {}

    // ---- exam-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExamResult(UUID examId, UUID courseId, String courseCode, UUID semesterId, UUID studentId, String matricNumber, String status,
                             Double score, double maxScore, String source, @JsonProperty("final") boolean finalResult, Instant updatedAt) {}

    public record ExamResults(List<ExamResult> items) {}

    // ---- student-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentRef(UUID id, UUID userId, String matricNumber, String fullName, String firstName, String email, UUID programmeId,
                             String programmeCode, String programmeName, int level, UUID centreId, String centreCode, String centreName, String status) {}

    public record Roster(List<StudentRef> items) {}

    // ---- identity-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffView(UUID id, String fullName, String email) {}

    public record StaffRole(String role, String scopeType, UUID scopeId, String scopeLabel) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffMember(UUID id, String fullName, String email, String status, List<StaffRole> roles) {}

    // ---- tenant-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TenantView(UUID id, String kind, String slug, String name, String shortName, String staffEmailDomain, String staffSignIn,
                             String status, String primaryColor, String accentColor, String portalUrl, String logoUrl) {}

    // ---- notification-service
    public record TenantLook(String name, String shortName, String primaryColor) {}

    public record Message(UUID userId, String email, String templateKey, Map<String, ?> vars, String link, TenantLook tenant) {}

    public record BulkRequest(List<Message> messages) {}
}
