package com.odel.academic.service;

import com.odel.academic.dto.CloseDtos.Outcome;
import com.odel.academic.dto.CloseDtos.StudentRef;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PromotionRulesTest {
    StudentRef student(int level, String status) {
        return new StudentRef(UUID.randomUUID(), UUID.randomUUID(), "WU/ODL/24/0153", "Adeola Okafor", "Adeola", "a@x", UUID.randomUUID(),
                "BSC-CSC", "B.Sc. Computer Science", level, null, "AKR", "Akure", status);
    }

    Outcome outcome(String standing, String graduation, String degreeClass, List<String> reasons) {
        return new Outcome(UUID.randomUUID(), "WU/ODL/24/0153", "Adeola Okafor", 200, new BigDecimal("3.28"), new BigDecimal("3.50"), standing,
                List.of(), graduation, degreeClass, reasons);
    }

    @Test
    void goodStandingMovesUpOneLevel() {
        PromotionRules.Decision decision = PromotionRules.decide(student(200, "ACTIVE"), outcome("GOOD", null, null, List.of()), 400, "2026/2027");
        assertThat(decision.kind()).isEqualTo(PromotionRules.Kind.PROMOTE);
        assertThat(decision.toLevel()).isEqualTo(300);
        assertThat(decision.toStatus()).isEqualTo("ACTIVE");
        assertThat(decision.changes()).isTrue();
    }

    @Test
    void aCarryOverDoesNotStopPromotion() {
        PromotionRules.Decision decision = PromotionRules.decide(student(200, "ACTIVE"), outcome("GOOD", null, null, List.of()), 400, "2026/2027");
        assertThat(decision.kind()).isEqualTo(PromotionRules.Kind.PROMOTE);
    }

    @Test
    void probationAndWithdrawStayWithANote() {
        PromotionRules.Decision probation = PromotionRules.decide(student(200, "ACTIVE"), outcome("PROBATION", null, null, List.of()), 400, "2026/2027");
        assertThat(probation.kind()).isEqualTo(PromotionRules.Kind.STAY);
        assertThat(probation.toLevel()).isEqualTo(200);
        assertThat(probation.reason()).isEqualTo("On probation: stays at 200L");
        assertThat(probation.changes()).isFalse();
        PromotionRules.Decision withdraw = PromotionRules.decide(student(300, "ACTIVE"), outcome("WITHDRAW", null, null, List.of()), 400, "2026/2027");
        assertThat(withdraw.reason()).isEqualTo("Advised to withdraw: stays at 300L");
    }

    @Test
    void anEligibleFinalYearStudentGraduates() {
        PromotionRules.Decision decision = PromotionRules.decide(student(200, "ACTIVE"), outcome("GOOD", "ELIGIBLE", "Second class upper", List.of()), 200, "2026/2027");
        assertThat(decision.kind()).isEqualTo(PromotionRules.Kind.GRADUATE);
        assertThat(decision.toStatus()).isEqualTo("GRADUATED");
        assertThat(decision.toLevel()).isEqualTo(200);
        assertThat(decision.reason()).isEqualTo("Eligible to graduate · Second class upper");
    }

    @Test
    void aFinalYearStudentNotYetEligibleStays() {
        PromotionRules.Decision decision = PromotionRules.decide(student(400, "ACTIVE"),
                outcome("GOOD", "NOT_ELIGIBLE", null, List.of("Units passed 120 of 150")), 400, "2026/2027");
        assertThat(decision.kind()).isEqualTo(PromotionRules.Kind.STAY);
        assertThat(decision.reason()).isEqualTo("Final level, not yet eligible to graduate (Units passed 120 of 150): stays at 400L");
    }

    @Test
    void noResultsSuspendedOrAlreadyGraduated() {
        assertThat(PromotionRules.decide(student(100, "IMPORTED"), null, 400, "2026/2027").reason())
                .isEqualTo("No published results in 2026/2027: stays at 100L");
        assertThat(PromotionRules.decide(student(200, "SUSPENDED"), outcome("GOOD", null, null, List.of()), 400, "2026/2027").kind())
                .isEqualTo(PromotionRules.Kind.STAY);
        assertThat(PromotionRules.decide(student(200, "GRADUATED"), null, 200, "2026/2027")).isNull();
    }
}
