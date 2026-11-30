package com.odel.assessment.repository;

import java.util.UUID;

/** Counts per assessment, worked out in the database. */
public final class Counts {
    private Counts() {}

    /** Submissions of one assignment: all, waiting to be marked, on hold, late, released. */
    public record SubmissionCounts(UUID assessmentId, long submitted, long toMark, long onHold, long late, long released) {}

    /** Submitted attempts of one quiz: students who attempted, short answers still to mark. */
    public record AttemptCounts(UUID assessmentId, long students, long toMark) {}
}
