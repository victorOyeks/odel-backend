package com.odel.registration.dto;

import java.util.List;
import java.util.UUID;

/** What registration-service answers other services on /internal/registration/**. */
public final class InternalDtos {
    private InternalDtos() {}

    public record Course(UUID courseId, String code, String title, int units, String kind) {}

    public record StudentCourses(boolean registered, UUID semesterId, UUID registrationId, String slipNumber, List<Course> courses, int totalUnits) {}

    public record StudentSummary(UUID semesterId, String semesterLabel, String state, boolean registered, int courseCount, int totalUnits,
                                 String slipNumber, long pendingRequests) {}

    public record CentreCount(UUID centreId, long registered) {}

    public record Summary(UUID semesterId, long registered, long lateRequestsPending, long changeRequestsPending, List<CentreCount> byCentre) {}

    /** A student registered for a course in a semester (content-service's class list, B3). */
    public record CourseStudent(UUID studentId, UUID userId, String matricNumber, String fullName, UUID centreId, String centreCode, String centreName) {}

    public record CourseStudents(UUID semesterId, List<CourseStudent> items) {}

    public record CentreMoved(UUID centreId, String centreCode, String centreName) {}

    public record CentreMovedResult(int requestsMoved, int registrationsMoved) {}

    /** results-service (B6): a course result that opens (failed) or clears (passed) a carry-over. */
    public record ResultCourse(UUID studentId, UUID courseId, String courseCode, String courseTitle, int units, int semester, boolean failed) {}

    public record FromResults(String fromSession, List<ResultCourse> items) {}

    public record FromResultsDone(int opened, int cleared) {}

    /** reporting-service (B7): one registration of the semester. */
    public record RegistrationRow(UUID studentId, UUID centreId, int courseCount, int totalUnits, List<UUID> courseIds) {}

    public record Registrations(UUID semesterId, List<RegistrationRow> items) {}
}
