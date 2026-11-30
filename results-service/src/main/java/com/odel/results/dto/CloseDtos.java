package com.odel.results.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** GET /internal/results/semesters/{id}/close: what academic-service needs to check and close a semester (B11). */
public final class CloseDtos {
    private CloseDtos() {}

    public record CloseSheet(UUID courseId, String courseCode, String status) {}

    /** A course the student must take again: FAILED (an F) or INCOMPLETE (an I still open at the close). */
    public record CarryCourse(
            UUID courseId,
            String courseCode,
            String courseTitle,
            int units,
            int semester,
            String reason) {}

    public record Incomplete(UUID studentId, String matricNumber, String fullName, UUID courseId, String courseCode) {}

    /** One student's published semester: standing, carry-overs and (at the programme's final level) graduation. */
    public record Outcome(
            UUID studentId,
            String matricNumber,
            String fullName,
            Integer level,
            BigDecimal gpa,
            BigDecimal cgpa,
            String standing,
            List<CarryCourse> carryOvers,
            String graduation,
            String degreeClass,
            List<String> graduationReasons) {}

    public record CloseData(
            UUID semesterId,
            List<CloseSheet> sheets,
            int changeRequestsPending,
            List<Incomplete> incompletes,
            List<Outcome> outcomes) {}
}
