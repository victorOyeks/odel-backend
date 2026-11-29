package com.odel.cbt.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What other services answer cbt-service on /internal/**. */
public final class PeerDtos {
    private PeerDtos() {}

    // ---- academic-service
    public record Window(LocalDate opensOn, LocalDate closesOn, LocalDate lateClosesOn) {}

    public record SemesterItem(UUID id, UUID sessionId, String sessionName, String sessionStatus, int number, String name, String label,
                               LocalDate startsOn, LocalDate endsOn, Window registration) {}

    public record Semesters(UUID currentSessionId, UUID currentSemesterId, List<SemesterItem> items) {}

    public record CbtRoom(UUID id, String name, int seats, int computers) {}

    public record CbtCentre(UUID id, String code, String name, boolean runsCbt, List<CbtRoom> rooms) {}

    public record CbtCentres(List<CbtCentre> items) {}

    public record SessionRef(UUID id, String name) {}

    public record CentreCoordinator(UUID centreId, String centreCode, String centreName, UUID userId) {}

    public record Coordinators(SessionRef session, List<CentreCoordinator> items) {}

    // ---- registration-service
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreCode, String centreName) {}

    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    // ---- student-service
    public record StudentRef(UUID id, UUID userId, String matricNumber, String fullName, String firstName, String email, UUID programmeId,
                             String programmeCode, String programmeName, int level, UUID centreId, String centreCode, String centreName,
                             String status) {}

    public record Roster(List<StudentRef> items) {}

    // ---- payment-service
    public record FeeStatus(UUID studentId, UUID semesterId, String status, boolean paid) {}

    public record FeeStatuses(List<FeeStatus> items) {}

    public record FeeBulkIn(UUID semesterId, List<UUID> studentIds) {}

    // ---- identity-service
    public record StaffView(UUID id, String fullName, String email) {}

    public record StaffRole(String role, String scopeType, UUID scopeId, String scopeLabel) {}

    public record Staff(UUID id, String fullName, String email, String status, List<StaffRole> roles) {}

    // ---- tenant-service
    public record TenantView(UUID id, String kind, String slug, String name, String shortName, String staffEmailDomain, String staffSignIn,
                             String status, String primaryColor, String accentColor, String portalUrl, String logoUrl) {}

    // ---- notification-service
    public record TenantLook(String name, String shortName, String primaryColor) {}

    public record Attachment(String fileName, String contentType, String base64) {}

    public record Message(UUID userId, String email, String templateKey, Map<String, ?> vars, String link, TenantLook tenant,
                          List<Attachment> attachments) {}

    public record BulkRequest(List<Message> messages) {}
}
