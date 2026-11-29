package com.odel.results.service;

import com.odel.results.dto.PeerDtos.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The arithmetic: grades from the bands, missing never zero, absent and incomplete, exam scaling, GPA, CGPA, carry-overs, standing, graduation. */
class ResultMathTest {
    static final List<DegreeClass> CLASSES = List.of(new DegreeClass("First class", new BigDecimal("4.50")), new DegreeClass("Second class upper", new BigDecimal("3.50")),
            new DegreeClass("Second class lower", new BigDecimal("2.40")), new DegreeClass("Third class", new BigDecimal("1.50")), new DegreeClass("Pass", new BigDecimal("1.00")));
    static final Standing STANDING = new Standing(new BigDecimal("1.00"), 2, true, CLASSES);
    static final Rules RULES = rules(30, 70, true);

    static Rules rules(int ca, int exam, boolean round) {
        return new Rules(1, ca, exam, 40, 5, round, List.of(new Band("A", 70, 100, 5, ""), new Band("B", 60, 69, 4, ""), new Band("C", 50, 59, 3, ""),
                new Band("D", 45, 49, 2, ""), new Band("E", 40, 44, 1, ""), new Band("F", 0, 39, 0, "")), STANDING);
    }

    static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void gradesComeFromTheBands() {
        ResultMath.Graded a = ResultMath.grade(RULES, d("24"), d("48"), d("70"), "SCORED", null);
        assertThat(a.total()).isEqualTo(72);
        assertThat(a.grade()).isEqualTo("A");
        assertThat(a.point()).isEqualTo(5);
        assertThat(ResultMath.grade(RULES, d("21"), d("34"), d("70"), "SCORED", null).grade()).isEqualTo("C");
        assertThat(ResultMath.grade(RULES, d("21"), d("42"), d("70"), "SCORED", null).grade()).isEqualTo("B");
        assertThat(ResultMath.grade(RULES, d("10"), d("25"), d("70"), "SCORED", null).point()).isZero();
    }

    @Test
    void totalsRoundHalfUpOnlyWhenTheRulesSaySo() {
        assertThat(ResultMath.grade(RULES, d("19.5"), d("50"), d("70"), "SCORED", null).total()).isEqualTo(70);
        assertThat(ResultMath.grade(RULES, d("19.5"), d("50"), d("70"), "SCORED", null).grade()).isEqualTo("A");
        Rules floor = rules(30, 70, false);
        assertThat(ResultMath.grade(floor, d("19.5"), d("50"), d("70"), "SCORED", null).total()).isEqualTo(69);
        assertThat(ResultMath.grade(floor, d("19.5"), d("50"), d("70"), "SCORED", null).grade()).isEqualTo("B");
    }

    @Test
    void anExamMarkedOutOfAnotherTotalIsScaledToTheExamWeight() {
        // 50 of 100 under a 70% exam is 35.
        ResultMath.Graded g = ResultMath.grade(RULES, d("20"), d("50"), d("100"), "SCORED", null);
        assertThat(g.exam()).isEqualByComparingTo("35");
        assertThat(g.total()).isEqualTo(55);
        // Another programme's 40/60 weights: 35 of 70 is 30.
        assertThat(ResultMath.grade(rules(40, 60, true), d("30"), d("35"), d("70"), "SCORED", null).total()).isEqualTo(60);
        assertThat(ResultMath.plain(d("20.00")).toString()).isEqualTo("20");
        assertThat(ResultMath.plain(d("17.50")).toString()).isEqualTo("17.5");
    }

    @Test
    void aMissingScoreIsNeverCountedAsZero() {
        ResultMath.Graded noCa = ResultMath.grade(RULES, null, d("60"), d("70"), "SCORED", null);
        assertThat(noCa.grade()).isNull();
        assertThat(noCa.total()).isNull();
        assertThat(noCa.counted()).isFalse();
        assertThat(noCa.flag()).isEqualTo("No coursework");
        ResultMath.Graded noExam = ResultMath.grade(RULES, d("20"), null, null, "INCOMPLETE", null);
        assertThat(noExam.grade()).isNull();
        assertThat(noExam.missing()).containsExactly("EXAM");
        assertThat(noExam.flag()).isEqualTo("Exam score missing");
        assertThat(ResultMath.grade(RULES, d("20"), null, null, "ABSENT", null).flag()).isEqualTo("Absent from the exam");
        assertThat(ResultMath.grade(RULES, d("20"), null, null, "MARKING", null).flag()).isEqualTo("Exam marking not complete");
        assertThat(ResultMath.grade(RULES, null, null, null, "NONE", null).flag()).isEqualTo("No coursework · exam score missing");
    }

    @Test
    void absentWithoutAReasonCountsZeroAndIncompleteIsGradeI() {
        ResultMath.Graded absent = ResultMath.grade(RULES, d("20"), null, null, "ABSENT", "ABSENT");
        assertThat(absent.total()).isEqualTo(20);
        assertThat(absent.grade()).isEqualTo("F");
        assertThat(absent.flag()).isEqualTo("Absent without a reason: 0 for the exam");
        ResultMath.Graded inc = ResultMath.grade(RULES, d("20"), null, null, "INCOMPLETE", "INCOMPLETE");
        assertThat(inc.grade()).isEqualTo("I");
        assertThat(inc.point()).isNull();
        assertThat(inc.counted()).isFalse();
        // A decision on a complete row changes nothing.
        assertThat(ResultMath.grade(RULES, d("20"), d("50"), d("70"), "SCORED", "INCOMPLETE").grade()).isEqualTo("A");
    }

    @Test
    void gpaRoundsHalfUpToTwoPlaces() {
        assertThat(ResultMath.gpa(59, 18)).isEqualByComparingTo("3.28");
        assertThat(ResultMath.gpa(62, 18)).isEqualByComparingTo("3.44");
        assertThat(ResultMath.gpa(189, 54)).isEqualByComparingTo("3.50");
        assertThat(ResultMath.gpa(192, 54)).isEqualByComparingTo("3.56");
        assertThat(ResultMath.gpa(1, 8)).isEqualByComparingTo("0.13"); // 0.125 → 0.13
        assertThat(ResultMath.gpa(0, 0)).isEqualByComparingTo("0.00");
    }

    static ResultMath.CourseResult c(String code, int units, Integer point) {
        return new ResultMath.CourseResult(code, units, point);
    }

    @Test
    void adeolasStoryCgpaCarryOverAndTheCorrection() {
        ResultMath.TermIn s1 = new ResultMath.TermIn(ResultMath.key("2025/2026", 1), "2025/2026", 1, 100,
                List.of(c("CSC 101", 3, 5), c("MTH 101", 3, 5), c("PHY 101", 3, 4), c("CHM 101", 3, 4), c("GST 101", 2, 3), c("GST 103", 2, 2), c("CSC 103", 2, 2)));
        ResultMath.TermIn s2 = new ResultMath.TermIn(ResultMath.key("2025/2026", 2), "2025/2026", 2, 100,
                List.of(c("CSC 102", 3, 5), c("MTH 102", 3, 4), c("PHY 102", 3, 4), c("STA 102", 3, 3), c("GST 102", 2, 3), c("CSC 104", 2, 2), c("CSC 106", 2, 2)));
        ResultMath.TermIn s3 = new ResultMath.TermIn(ResultMath.key("2026/2027", 1), "2026/2027", 1, 200,
                List.of(c("CSC 201", 3, 5), c("CSC 203", 3, 3), c("CSC 205", 2, 5), c("GST 201", 2, 4), c("STA 201", 3, 0), c("CSC 209", 2, 4), c("MTH 211", 3, 3)));
        List<ResultMath.TermOut> out = ResultMath.terms(List.of(s3, s1, s2), d("1.00"), 2);
        assertThat(out.get(0).gpa()).isEqualByComparingTo("3.78");
        assertThat(out.get(1).gpa()).isEqualByComparingTo("3.44");
        ResultMath.TermOut now = out.get(2);
        assertThat(now.gpa()).isEqualByComparingTo("3.28");
        assertThat(now.cgpa()).isEqualByComparingTo("3.50");
        assertThat(now.cumUnits()).isEqualTo(54);
        assertThat(now.cumUnitsPassed()).isEqualTo(51);
        assertThat(now.carryOversOutstanding()).containsExactly("STA 201");
        assertThat(now.failedHere()).containsExactly("STA 201");
        // CSC 203 C → B.
        ResultMath.TermIn fixed = new ResultMath.TermIn(s3.key(), "2026/2027", 1, 200,
                List.of(c("CSC 201", 3, 5), c("CSC 203", 3, 4), c("CSC 205", 2, 5), c("GST 201", 2, 4), c("STA 201", 3, 0), c("CSC 209", 2, 4), c("MTH 211", 3, 3)));
        ResultMath.TermOut after = ResultMath.terms(List.of(s1, s2, fixed), d("1.00"), 2).get(2);
        assertThat(after.gpa()).isEqualByComparingTo("3.44");
        assertThat(after.cgpa()).isEqualByComparingTo("3.56");
    }

    @Test
    void aCarryOverIsClearedWhenPassedLaterAndAnIncompleteIsPending() {
        ResultMath.TermIn a = new ResultMath.TermIn("2025/2026#1", "2025/2026", 1, 100, List.of(c("CSC 103", 3, 0), c("MTH 101", 3, 4)));
        ResultMath.TermIn b = new ResultMath.TermIn("2025/2026#2", "2025/2026", 2, 100, List.of(c("CSC 103", 3, 3), c("PHY 102", 2, null)));
        List<ResultMath.TermOut> out = ResultMath.terms(List.of(a, b), d("1.00"), 2);
        assertThat(out.get(0).carryOversOutstanding()).containsExactly("CSC 103");
        assertThat(out.get(1).carryOversOutstanding()).isEmpty();
        assertThat(out.get(1).pending()).isEqualTo(1);
        assertThat(out.get(1).units()).as("the incomplete course is left out").isEqualTo(3);
        // Every attempt counts in CGPA: (0 + 12 + 9) / 9.
        assertThat(out.get(1).cgpa()).isEqualByComparingTo("2.33");
    }

    @Test
    void probationThenAdvisedToWithdrawAfterTwoSemestersInARow() {
        ResultMath.TermIn a = new ResultMath.TermIn("2025/2026#1", "2025/2026", 1, 100, List.of(c("A", 18, 1)));
        ResultMath.TermIn b = new ResultMath.TermIn("2025/2026#2", "2025/2026", 2, 100, List.of(c("B", 18, 0)));
        ResultMath.TermIn c2 = new ResultMath.TermIn("2026/2027#1", "2026/2027", 1, 200, List.of(c("C", 18, 0)));
        ResultMath.TermIn d2 = new ResultMath.TermIn("2026/2027#2", "2026/2027", 2, 200, List.of(c("D", 36, 5)));
        List<ResultMath.TermOut> out = ResultMath.terms(List.of(a, b, c2, d2), d("1.00"), 2);
        assertThat(out.get(0).standing()).as("CGPA 1.00 is not below 1.00").isEqualTo("GOOD");
        assertThat(out.get(1).standing()).isEqualTo("PROBATION");
        assertThat(out.get(2).standing()).isEqualTo("WITHDRAW");
        assertThat(out.get(3).standing()).as("CGPA back to 2.25").isEqualTo("GOOD");
    }

    @Test
    void graduationAtTheFinalLevelOnly() {
        assertThat(ResultMath.graduation(200, 400, 150, 1, 51, d("3.50"), List.of("STA 201"), 0, true, CLASSES)).isNull();
        ResultMath.Graduation ok = ResultMath.graduation(200, 200, 54, 1, 54, d("4.33"), List.of(), 0, true, CLASSES);
        assertThat(ok.status()).isEqualTo("ELIGIBLE");
        assertThat(ok.degreeClass()).isEqualTo("Second class upper");
        ResultMath.Graduation carry = ResultMath.graduation(400, 400, 150, 2, 150, d("3.10"), List.of("STA 201"), 0, true, CLASSES);
        assertThat(carry.status()).isEqualTo("NOT_ELIGIBLE");
        assertThat(carry.reasons()).containsExactly("1 carry-over still outstanding (STA 201)");
        assertThat(ResultMath.graduation(400, 400, 150, 2, 150, d("3.10"), List.of("STA 201"), 0, false, CLASSES).status()).isEqualTo("ELIGIBLE");
        ResultMath.Graduation units = ResultMath.graduation(400, 400, 150, 2, 141, d("4.60"), List.of(), 1, true, CLASSES);
        assertThat(units.reasons()).containsExactly("Units passed 141 of 150", "1 course is incomplete");
        assertThat(ResultMath.graduation(400, 400, null, 1, 160, d("3.00"), List.of(), 0, true, CLASSES).reasons())
                .containsExactly("The final level's second semester is still to come");
        assertThat(ResultMath.graduation(400, 400, null, 2, 160, d("0.90"), List.of(), 0, true, CLASSES).reasons())
                .containsExactly("CGPA 0.90 is below the lowest class of degree");
        assertThat(ResultMath.degreeClass(d("4.50"), CLASSES)).isEqualTo("First class");
    }
}
