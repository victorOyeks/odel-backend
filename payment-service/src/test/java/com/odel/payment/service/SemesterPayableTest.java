package com.odel.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.odel.common.ApiException;
import com.odel.payment.dto.PeerDtos.Semester;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A 2nd semester's fee waits until the director opens the semester (B11, owner decision 1 Dec 2026). */
class SemesterPayableTest {

    private Semester semester(int number, Boolean openForPayment) {
        return new Semester(UUID.randomUUID(), UUID.randomUUID(), "2026/2027", "ACTIVE", number,
                number == 1 ? "1st semester" : "2nd semester",
                number == 1 ? "2026/2027 · 1st semester" : "2026/2027 · 2nd semester",
                null, null, openForPayment);
    }

    @Test
    void anOpenSemesterCanBePaidFor() {
        assertThatCode(() -> FeeService.requirePayable(semester(1, true))).doesNotThrowAnyException();
        assertThatCode(() -> FeeService.requirePayable(semester(2, true))).doesNotThrowAnyException();
    }

    @Test
    void aSecondSemesterNotOpenedYetIsRefusedWithAPlainMessage() {
        assertThatThrownBy(() -> FeeService.requirePayable(semester(2, false)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("The fee for 2026/2027 · 2nd semester is not due yet");
    }

    @Test
    void anOlderAcademicServiceWithoutTheFlagCountsAsOpen() {
        assertThat(semester(2, null).payable()).isTrue();
    }
}
