package com.odel.registration.service;

import com.odel.registration.entity.Registration;
import com.odel.registration.entity.RegistrationCourse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** GET /internal/registration/registrations (reporting-service, B7): one row per registration with its own course ids. */
class RegistrationsFeedTest {
    static Registration reg(UUID student, UUID centre, int count, int units) {
        Registration r = new Registration();
        r.setId(UUID.randomUUID());
        r.setStudentId(student);
        r.setCentreId(centre);
        r.setCourseCount(count);
        r.setTotalUnits(units);
        return r;
    }

    static RegistrationCourse course(Registration r, UUID course) {
        RegistrationCourse c = new RegistrationCourse();
        c.setId(UUID.randomUUID());
        c.setRegistrationId(r.getId());
        c.setCourseId(course);
        return c;
    }

    @Test
    void eachRegistrationKeepsItsCourses() {
        UUID akure = UUID.randomUUID(), csc201 = UUID.randomUUID(), mth211 = UUID.randomUUID();
        Registration adeola = reg(UUID.randomUUID(), akure, 2, 6), emeka = reg(UUID.randomUUID(), UUID.randomUUID(), 1, 3);
        Registration none = reg(UUID.randomUUID(), akure, 0, 0);
        var rows = InternalService.rows(List.of(adeola, emeka, none), List.of(course(adeola, csc201), course(adeola, mth211), course(emeka, csc201)));
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).studentId()).isEqualTo(adeola.getStudentId());
        assertThat(rows.get(0).centreId()).isEqualTo(akure);
        assertThat(rows.get(0).courseIds()).containsExactlyInAnyOrder(csc201, mth211);
        assertThat(rows.get(0).totalUnits()).isEqualTo(6);
        assertThat(rows.get(1).courseIds()).containsExactly(csc201);
        assertThat(rows.get(2).courseIds()).isEmpty();
    }
}
