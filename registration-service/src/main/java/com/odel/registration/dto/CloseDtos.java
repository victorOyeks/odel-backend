package com.odel.registration.dto;

import java.util.List;
import java.util.UUID;

/** GET /internal/registration/semesters/{id}/close: what academic-service needs to check and close a semester (B11). */
public final class CloseDtos {
    private CloseDtos() {}

    /** A course with registered students this semester: it needs a published result sheet before the close. */
    public record CloseCourse(UUID courseId, String code, String title, int students) {}

    /**
     * registeredNotPaid: students registered whose fee is not paid (null when payment-service cannot say). Only the count: the fee
     * split is never shown to university staff.
     */
    public record CloseData(
            UUID semesterId,
            int registered,
            List<CloseCourse> courses,
            int lateRequestsPending,
            int changeRequestsPending,
            Integer registeredNotPaid) {}
}
