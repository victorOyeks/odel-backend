package com.odel.academic.dto;

import java.util.List;
import java.util.UUID;

/** What academic-service answers content-service on /internal/academic/teaching (B3): the catalogue with who teaches each course. */
public final class TeachingDtos {
    private TeachingDtos() {}

    public record CourseRef(UUID id, String code, String title, int units, int level, int semester) {}

    /**
     * examOfficerId: the course's exam officer in Staffing (B5 exam-service), null when none is named.
     * facilitators: each facilitator with the centre they look after (B9 facilitator groups); facilitatorIds stays for older readers.
     */
    public record TaughtCourse(
            CourseRef course,
            UUID lecturerId,
            List<UUID> facilitatorIds,
            UUID examOfficerId,
            List<Facilitator> facilitators) {}

    public record Facilitator(UUID userId, UUID centreId) {}

    public record SessionRef(UUID id, String name) {}

    public record Teaching(SessionRef session, List<TaughtCourse> items) {}
}
