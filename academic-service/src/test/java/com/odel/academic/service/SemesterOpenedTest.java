package com.odel.academic.service;

import com.odel.academic.entity.Semester;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SemesterOpenedTest {

    private static Semester semester(int number, Instant openedAt) {
        Semester semester = new Semester();
        semester.setNumber(number);
        semester.setOpenedAt(openedAt);
        return semester;
    }

    @Test
    void theFirstSemesterIsOpenWithItsSession() {
        assertThat(SessionService.opened(semester(1, null))).isTrue();
        assertThat(SessionService.semesterView(semester(1, null)).opened()).isTrue();
    }

    @Test
    void theSecondSemesterHasNotStartedUntilTheDirectorOpensIt() {
        assertThat(SessionService.semesterView(semester(2, null)).opened()).isFalse();
        assertThat(SessionService.semesterView(semester(2, null)).status()).as("its status alone still says OPEN").isEqualTo("OPEN");
        assertThat(SessionService.semesterView(semester(2, Instant.parse("2027-03-01T08:00:00Z"))).opened()).isTrue();
    }
}
