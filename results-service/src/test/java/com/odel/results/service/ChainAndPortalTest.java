package com.odel.results.service;

import com.odel.results.client.FakePortal;
import com.odel.results.client.PortalGateway.PortalRecord;
import com.odel.results.entity.Sheet;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The approval chain's order rules and where a sheet stands; the fake portal's rejections; statement codes. */
class ChainAndPortalTest {
    @Test
    void theOrderMustEndWithSenateAndNameEachStepOnce() {
        assertThat(Chain.check(Chain.DEFAULT)).isNull();
        assertThat(Chain.check(List.of("HOD", "DIRECTOR"))).isNull();
        assertThat(Chain.check(List.of())).isEqualTo("Choose at least one approval step.");
        assertThat(Chain.check(List.of("SENATE", "HOD"))).isEqualTo("Senate must be the last step.");
        assertThat(Chain.check(List.of("HOD", "HOD"))).isEqualTo("Each step can appear only once.");
        assertThat(Chain.check(List.of("HOD", "REGISTRAR"))).startsWith("REGISTRAR is not a step");
        assertThat(Chain.with("FACULTY_BOARD")).isEqualTo("With the faculty board");
        assertThat(Chain.who("SENATE")).isEqualTo("Senate");
    }

    static Sheet sheet(Sheet.Status status, int step) {
        Sheet s = new Sheet();
        s.setStatus(status);
        s.setStep(step);
        return s;
    }

    @Test
    void eachApprovalLocksTheStepsBefore() {
        // A sheet at the dean's step (1) has passed the HOD (0) and not reached the director (2).
        Sheet atDean = sheet(Sheet.Status.SUBMITTED, 1);
        assertThat(ApprovalService.reached(atDean, 0)).isTrue();
        assertThat(ApprovalService.reached(atDean, 1)).isTrue();
        assertThat(ApprovalService.reached(atDean, 2)).isFalse();
        // Returned and draft sheets have reached nothing; approved and published have passed every step.
        assertThat(ApprovalService.reached(sheet(Sheet.Status.RETURNED, 0), 0)).isFalse();
        assertThat(ApprovalService.reached(sheet(Sheet.Status.APPROVED, 3), 3)).isTrue();
        assertThat(ApprovalService.rank(sheet(Sheet.Status.DRAFT, 0))).isLessThan(ApprovalService.rank(atDean));
        assertThat(ApprovalService.rank(atDean)).isLessThan(ApprovalService.rank(sheet(Sheet.Status.APPROVED, 3)));
        assertThat(sheet(Sheet.Status.DRAFT, 0).editable()).isTrue();
        assertThat(sheet(Sheet.Status.RETURNED, 0).editable()).isTrue();
        assertThat(atDean.editable()).as("no score changes after submission except by a change request").isFalse();
        assertThat(sheet(Sheet.Status.PUBLISHED, 3).editable()).isFalse();
    }

    static PortalRecord rec(String matric, String code) {
        return new PortalRecord(matric, "Adeola Okafor", "2026/2027", 1, code, "x", 3, "24", "48", 72, "A", 5, "3.28", "3.50");
    }

    @Test
    void theFakePortalRejectsUnknownMatricNumbersAndCoursesUntilFixed() {
        FakePortal p = new FakePortal();
        assertThat(p.send(rec("WU/ODL/24/0153", "CSC 201")).status()).isEqualTo("ACCEPTED");
        assertThat(p.send(rec("WU/ODL/24/021", "CSC 201")).reason()).isEqualTo("Matric number WU/ODL/24/021 is not on the university portal.");
        p.unknownCourses(Set.of("csc211"));
        assertThat(p.send(rec("WU/ODL/24/0219", "CSC 211")).fix()).isEqualTo("Ask the ICT unit to add CSC 211 to 2026/2027 on the portal, then retry.");
        p.unknownCourses(Set.of());
        assertThat(p.send(rec("WU/ODL/24/0219", "CSC 211")).status()).as("the retry after the fix").isEqualTo("ACCEPTED");
    }

    @Test
    void statementCodesUseTheUnambiguousAlphabet() {
        assertThat(TermService.looksLikeCode("ODR-7K2M-X9QP")).isTrue();
        assertThat(TermService.looksLikeCode("ODR-7K2M-X9Q0")).as("no zero").isFalse();
        assertThat(TermService.looksLikeCode("ODR-IK2M-X9QP")).as("no I").isFalse();
    }
}
