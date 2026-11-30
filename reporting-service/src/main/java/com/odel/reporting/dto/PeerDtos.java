package com.odel.reporting.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What reporting-service reads from the other services' /internal/** APIs (only the fields it uses; the rest is ignored). */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic
    public record Window(LocalDate opensOn, LocalDate closesOn, LocalDate lateClosesOn) {}

    public record SemesterItem(UUID id, UUID sessionId, String sessionName, String sessionStatus, int number, String name, String label,
                               LocalDate startsOn, LocalDate endsOn, Window registration) {}

    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    public record SessionRef(UUID id, String name) {}

    public record ProgrammeRef(UUID id, String code, String name, List<Integer> levels, UUID departmentId, String departmentName, UUID facultyId) {}

    public record CentreRef(UUID id, String code, String name, String phone) {}

    public record Reference(SessionRef currentSession, List<SessionRef> sessions, List<ProgrammeRef> programmes, List<CentreRef> centres) {}

    public record DepartmentRef(UUID id, String name, String code, UUID facultyId) {}

    public record FacultyRef(UUID id, String name, String code) {}

    public record CourseHome(UUID id, String code, UUID departmentId, List<UUID> programmeIds) {}

    public record Grading(SessionRef session, List<DepartmentRef> departments, List<FacultyRef> faculties, List<CourseHome> courses) {}

    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    public record TaughtCourse(CourseRef course, UUID lecturerId, List<UUID> facilitatorIds, UUID examOfficerId) {}

    public record Teaching(SessionRef session, List<TaughtCourse> items) {}

    public record CentreCoordinator(UUID centreId, String centreCode, String centreName, UUID userId) {}

    public record Coordinators(SessionRef session, List<CentreCoordinator> items) {}

    public record CbtRoom(UUID id, String name, int seats, int computers) {}

    public record CbtCentre(UUID id, String code, String name, boolean runsCbt, List<CbtRoom> rooms) {}

    public record CbtCentres(List<CbtCentre> items) {}

    // ---- student
    public record StudentRef(UUID id, UUID userId, String matricNumber, String fullName, String firstName, String email, UUID programmeId,
                             String programmeCode, String programmeName, int level, UUID centreId, String centreCode, String centreName, String status) {}

    public record Roster(List<StudentRef> items) {}

    // ---- registration
    public record RegistrationRow(UUID studentId, UUID centreId, int courseCount, int totalUnits, List<UUID> courseIds) {}

    public record Registrations(UUID semesterId, List<RegistrationRow> items) {}

    // ---- payment (paid or not only: never amounts or the split)
    public record PaymentSummary(UUID semesterId, long paid, List<UUID> paidStudentIds) {}

    // ---- identity
    public record SignIn(UUID studentId, UUID userId, Instant lastSignInAt) {}

    public record SignIns(List<SignIn> items) {}

    public record StaffRole(String role, String scopeType, UUID scopeId, String scopeLabel) {}

    public record UserRef(UUID id, String fullName) {}

    public record StaffMember(UUID id, String fullName, String email, String status, List<StaffRole> roles) {}

    // ---- content
    public record ContentActivity(UUID studentId, UUID courseId, Instant lastSeenAt) {}

    public record ContentActivities(List<ContentActivity> items) {}

    public record WeekReadiness(int number, String title, LocalDate opensOn, int items) {}

    public record CourseReadiness(UUID courseId, UUID offeringId, List<WeekReadiness> weeks) {}

    public record Readiness(List<CourseReadiness> items) {}

    // ---- live
    public record LiveClass(UUID classId, UUID courseId, Instant startsAt, Instant endsAt, boolean cancelled, boolean attendanceTaken) {}

    public record LiveClasses(List<LiveClass> items) {}

    public record LiveAttendance(UUID studentId, UUID courseId, int present, int total, Instant lastAttendedAt) {}

    public record LiveAttendances(List<LiveAttendance> items) {}

    // ---- results
    public record OverviewSheet(UUID courseId, String courseCode, UUID departmentId, UUID facultyId, String status, String stepKind) {}

    public record Outcome(UUID centreId, UUID programmeId, UUID courseId, int graded, int passed) {}

    public record ResultsOverview(UUID semesterId, String sessionName, Integer semesterNumber, List<OverviewSheet> sheets, List<Outcome> outcomes) {}

    // ---- centre-service (B7 interface)
    public record CheckIn(UUID studentId, UUID centreId, UUID sessionId, String kind, String status, Instant at) {}

    public record CheckIns(List<CheckIn> items) {}

    // ---- tenant
    public record TenantView(UUID id, String kind, String slug, String name, String shortName, String status) {}

    // ---- assessment-service (B8; the B10 assessment-completion hook)
    /** One student's coursework in the semester: how many assessments were set for her courses and how many she completed. */
    public record CompletionItem(UUID studentId, int set, int done) {}

    public record AssessmentCompletion(List<CompletionItem> items) {}
}
