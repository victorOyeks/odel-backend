package com.odel.academic.dto;

import java.util.List;
import java.util.UUID;

/** What academic-service answers content-service on /internal/academic/teaching (B3): the catalogue with who teaches each course. */
public final class TeachingDtos {
    private TeachingDtos() {}

    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    /** A facilitator and the centre whose students he looks after for this course (B8 marking groups). */
    public record CentreFacilitator(UUID centreId, UUID userId) {}

    /**
     * examOfficerId: the course's exam officer in Staffing (B5 exam-service), null when none is named.
     * facilitators: who facilitates the course at which centre (B8 assessment-service: who marks each group).
     */
    public record TaughtCourse(
            CourseRef course,
            UUID lecturerId,
            List<UUID> facilitatorIds,
            UUID examOfficerId,
            List<CentreFacilitator> facilitators
    ) {}

    public record SessionRef(UUID id, String name) {}

    public record Teaching(SessionRef session, List<TaughtCourse> items) {}
}
