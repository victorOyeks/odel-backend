package com.odel.assessment.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What assessment-service reads from (and sends to) the other services' /internal/** APIs. Unknown fields are ignored. */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SemesterItem(UUID id, UUID sessionId, String sessionName, String sessionStatus, int number, String name, String label,
                               LocalDate startsOn, LocalDate endsOn) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SessionRef(UUID id, String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreFacilitator(UUID centreId, UUID userId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaughtCourse(CourseRef course, UUID lecturerId, List<UUID> facilitatorIds, List<CentreFacilitator> facilitators) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Teaching(SessionRef session, List<TaughtCourse> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Rules(int caWeight, int examWeight) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProgrammeRules(UUID id, Rules rules) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseHome(UUID id, String code, UUID departmentId, List<UUID> programmeIds) {}

    /** Where each course belongs (for its HOD) and the CA weight of its rules. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Grading(Rules defaultRules, List<ProgrammeRules> programmes, List<CourseHome> courses) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreRef(UUID id, String code, String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reference(List<CentreRef> centres) {}

    // ---- student-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentRef(UUID id, UUID userId, String matricNumber, String fullName, String firstName, String email, UUID centreId,
                             String centreName, String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Roster(List<StudentRef> items) {}

    // ---- registration-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegCourse(UUID courseId, String code, String title) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentCourses(boolean registered, UUID semesterId, List<RegCourse> courses) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreCode, String centreName) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    // ---- results-service (B6 hook)
    public record CaItem(UUID studentId, BigDecimal score) {}

    public record CaIn(UUID courseId, UUID semesterId, String source, List<CaItem> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CaApplied(int applied, int skipped) {}

    // ---- identity-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffView(UUID id, String fullName, String email) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffRole(String role, String scopeType, UUID scopeId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffMember(UUID id, String fullName, String status, List<StaffRole> roles) {}

    // ---- tenant-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TenantView(UUID id, String name, String shortName, String primaryColor, String portalUrl) {}

    public record TenantLook(String name, String shortName, String primaryColor) {}

    // ---- notification-service
    public record Message(UUID userId, String email, String templateKey, Map<String, ?> vars, String link, TenantLook tenant) {}

    public record BulkRequest(List<Message> messages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BulkResponse(List<UUID> ids) {}
}
