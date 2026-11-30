package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.CarryCourse;
import com.odel.academic.dto.CloseDtos.RegistrationClose;
import com.odel.common.internal.InternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** registration-service (B11): what a semester's close needs, and the carry-overs it opens. */
@Component
public class RegistrationClient {
    public record CarryItem(
            UUID studentId,
            UUID courseId,
            String courseCode,
            String courseTitle,
            int units,
            int semester,
            boolean failed) {}

    public record FromResults(String fromSession, List<CarryItem> items) {}

    public record FromResultsDone(int opened, int cleared) {}

    private final InternalClient internal;
    private final String baseUrl;

    public RegistrationClient(InternalClient internal, @Value("${ODEL_REGISTRATION_URL:http://127.0.0.1:9307}") String baseUrl) {
        this.internal = internal;
        this.baseUrl = baseUrl;
    }

    public RegistrationClose closeData(UUID semesterId) {
        return internal.getAt(baseUrl, "/internal/registration/semesters/" + semesterId + "/close", RegistrationClose.class);
    }

    /** Opens a carry-over for each failed or still-Incomplete course (one already open is left as it is). */
    public FromResultsDone openCarryOvers(String fromSession, List<CarryItem> items) {
        if (items.isEmpty()) {
            return new FromResultsDone(0, 0);
        }
        return internal.postAt(baseUrl, "/internal/registration/carry-overs/from-results", new FromResults(fromSession, items), FromResultsDone.class);
    }

    public static CarryItem item(UUID studentId, CarryCourse course) {
        return new CarryItem(
                studentId,
                course.courseId(),
                course.courseCode(),
                course.courseTitle(),
                course.units(),
                course.semester(),
                true);
    }
}
