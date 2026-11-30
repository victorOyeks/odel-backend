package com.odel.support.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What support-service reads from (and sends to) the other services' /internal/** APIs. Unknown fields are ignored. */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SemesterItem(
            UUID id,
            UUID sessionId,
            String sessionName,
            int number,
            String label,
            LocalDate startsOn,
            LocalDate endsOn) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreRef(UUID id, String code, String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reference(List<CentreRef> centres) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CentreCoordinator(UUID centreId, String centreName, UUID userId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Coordinators(List<CentreCoordinator> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Facilitator(UUID userId, UUID centreId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaughtCourse(CourseRef course, UUID lecturerId, List<UUID> facilitatorIds, List<Facilitator> facilitators) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SessionRef(UUID id, String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Teaching(SessionRef session, List<TaughtCourse> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseInfo(UUID id, String code, String title, int semester) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Courses(List<CourseInfo> items) {}

    // ---- student-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentRef(
            UUID id,
            UUID userId,
            String matricNumber,
            String fullName,
            String firstName,
            String email,
            UUID centreId,
            String centreName) {}

    // ---- registration-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegCourse(UUID courseId, String code, String title) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudentCourses(boolean registered, UUID semesterId, List<RegCourse> courses) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreName) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    // ---- reporting-service (activity, the same interface centre-service reads)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ActivityItem(UUID studentId, Instant lastActiveAt, boolean inactive, Integer daysInactive) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Activity(List<ActivityItem> items, Instant computedAt) {}

    // ---- identity-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserView(UUID id, String fullName, String email) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StaffMember(UUID id, String fullName, String email, String status) {}

    // ---- tenant-service
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TenantView(UUID id, String name, String shortName, String primaryColor, String portalUrl) {}

    public record TenantLook(String name, String shortName, String primaryColor) {}

    // ---- centre-service (the facilitator's message)
    public record Sender(UUID userId, String name, String role) {}

    public record GroupMessageIn(List<UUID> studentIds, String subject, String body, Sender sender) {}

    // ---- notification-service
    public record Message(UUID userId, String email, String templateKey, Map<String, ?> vars, String link, TenantLook tenant) {}

    public record BulkRequest(List<Message> messages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BulkResponse(List<UUID> ids) {}
}
