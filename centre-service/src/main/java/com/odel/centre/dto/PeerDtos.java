package com.odel.centre.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What centre-service reads from (and sends to) the other services' /internal/** APIs. Unknown fields are ignored. */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SemesterItem(UUID id, UUID sessionId, String sessionName, String sessionStatus, int number, String name, String label,
                               LocalDate startsOn, LocalDate endsOn) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SessionRef(UUID id, String name, String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProgrammeRef(UUID id, String code, String name, List<Integer> levels, UUID departmentId, String departmentName, UUID facultyId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreRef(UUID id, String code, String name, String phone) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reference(SessionRef currentSession, List<SessionRef> sessions, List<ProgrammeRef> programmes, List<CentreRef> centres) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CbtRoom(UUID id, String name, int seats, int computers) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CbtCentre(UUID id, String code, String name, boolean runsCbt, List<CbtRoom> rooms) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CbtCentres(List<CbtCentre> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreCoordinator(UUID centreId, String centreCode, String centreName, UUID userId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Coordinators(SessionRef session, List<CentreCoordinator> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaughtCourse(CourseRef course, UUID lecturerId, List<UUID> facilitatorIds, UUID examOfficerId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Teaching(SessionRef session, List<TaughtCourse> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseInfo(UUID id, String code, String title, int units, int level, int semester, String kind) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Courses(List<CourseInfo> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DepartmentRef(UUID id, String name, String code, UUID facultyId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseHome(UUID id, String code, UUID departmentId, List<UUID> programmeIds) {}

    /** Only where each course belongs (for its HOD); the grading rules themselves are not read here. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Structure(List<DepartmentRef> departments, List<CourseHome> courses) {}

    // ---- student-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentRef(UUID id, UUID userId, String matricNumber, String fullName, String firstName, String email, UUID programmeId,
                             String programmeCode, String programmeName, int level, UUID centreId, String centreCode, String centreName,
                             String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Roster(List<StudentRef> items) {}

    // ---- registration-service
    public record RegStatusIn(UUID semesterId, List<UUID> studentIds) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegStatus(UUID studentId, boolean registered, int courseCount, int totalUnits) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegStatuses(UUID semesterId, List<RegStatus> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegCourse(UUID courseId, String code, String title, int units, String kind) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentCourses(boolean registered, UUID semesterId, UUID registrationId, String slipNumber, List<RegCourse> courses, int totalUnits) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreCode, String centreName) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    // ---- payment-service (the student's fee, never the split)
    public record FeeBulkIn(UUID semesterId, List<UUID> studentIds) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FeeStatus(UUID studentId, UUID semesterId, String label, String status, String feeStatus, boolean paid, Instant paidAt,
                            String reference, BigDecimal amount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FeeStatuses(List<FeeStatus> items) {}

    // ---- cbt-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoomView(UUID id, String name, String letter, int seats, int computers, List<String> outOfOrder, int workingSeats) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoomCheck(UUID id, UUID roomId, LocalDate checkedOn, boolean allWorking, List<String> faultySeats, String note, String by, Instant at) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreRooms(List<RoomView> items, RoomCheck lastCheck) {}

    // ---- reporting-service (activity; docs/api-b7-centres.md section 12)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ActivityItem(UUID studentId, Instant lastActiveAt, boolean inactive, Integer daysInactive, Integer attendancePercent) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Activity(List<ActivityItem> items, Instant computedAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ActivitySummary(int students, int inactive, Integer weeklyActivePercent, Instant computedAt) {}

    // ---- identity-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffView(UUID id, String fullName, String email) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffRole(String role, String scopeType, UUID scopeId, String scopeLabel) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffMember(UUID id, String fullName, String email, String status, List<StaffRole> roles) {}

    // ---- tenant-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TenantView(UUID id, String kind, String slug, String name, String shortName, String staffEmailDomain, String staffSignIn,
                             String status, String primaryColor, String accentColor, String portalUrl, String logoUrl) {}

    public record TenantLook(String name, String shortName, String primaryColor) {}

    // ---- notification-service
    public record Message(UUID userId, String email, String templateKey, Map<String, ?> vars, String link, TenantLook tenant) {}

    public record BulkRequest(List<Message> messages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BulkResponse(List<UUID> ids) {}

    public record StatusRequest(List<UUID> ids) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DeliveryStatus(UUID id, String status, String error, Instant sentAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusResponse(List<DeliveryStatus> items) {}
}
