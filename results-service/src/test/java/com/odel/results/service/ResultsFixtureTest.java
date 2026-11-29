package com.odel.results.service;

import com.odel.results.dto.PeerDtos.*;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Done when: results match a hand-worked spreadsheet for 200 students." The fixture (results-200-courses.csv, results-200-students.csv)
 * holds 200 synthetic students: earlier semesters, seven courses this semester with coursework in halves, exams out of 70 or 100, one exam
 * missing for every 13th student (absent without a reason, or incomplete), and the expected total, grade, point, GPA, CGPA, standing and
 * carry-overs worked out outside this code (gen-results-200.py beside the fixture: Python Decimal, seeded, so it can be made again). This test checks the engine
 * against the fixture, and checks the fixture again with its own integer arithmetic (hundredths, half up), so neither can drift alone.
 */
class ResultsFixtureTest {
    record CourseRow(String student, String course, int units, BigDecimal ca, BigDecimal exam, BigDecimal examMax, String decision,
                     Integer total, String grade, Integer point) {}

    record StudentRow(String student, List<String[]> prior, int units, int points, BigDecimal gpa, BigDecimal cgpa, String standing, List<String> carry) {}

    static List<String[]> read(String name) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(ResultsFixtureTest.class.getResourceAsStream("/" + name)), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) if (!line.isBlank()) out.add(line.split(",", -1));
        }
        return out;
    }

    static BigDecimal dec(String s) {
        return s.isEmpty() ? null : new BigDecimal(s);
    }

    static Integer num(String s) {
        return s.isEmpty() ? null : Integer.valueOf(s);
    }

    @Test
    void twoHundredStudentsMatchTheHandWorkedResults() throws Exception {
        Map<String, List<CourseRow>> courses = new LinkedHashMap<>();
        for (String[] c : read("results-200-courses.csv")) {
            courses.computeIfAbsent(c[0], k -> new ArrayList<>()).add(new CourseRow(c[0], c[1], Integer.parseInt(c[2]), dec(c[3]), dec(c[4]), dec(c[5]),
                    c[6].isEmpty() ? null : c[6], num(c[7]), c[8], num(c[9])));
        }
        List<StudentRow> students = new ArrayList<>();
        for (String[] s : read("results-200-students.csv")) {
            List<String[]> prior = s[1].isEmpty() ? List.of() : Arrays.stream(s[1].split(";")).map(x -> x.split(":")).toList();
            students.add(new StudentRow(s[0], prior, Integer.parseInt(s[2]), Integer.parseInt(s[3]), new BigDecimal(s[4]), new BigDecimal(s[5]), s[6],
                    s[7].isEmpty() ? List.of() : List.of(s[7].split("\\|"))));
        }
        assertThat(students).hasSize(200);
        Rules rules = ResultMathTest.RULES;
        int checkedCourses = 0;
        for (StudentRow st : students) {
            List<ResultMath.TermIn> terms = new ArrayList<>();
            Map<String, List<ResultMath.CourseResult>> priorBySem = new TreeMap<>();
            for (String[] p : st.prior()) priorBySem.computeIfAbsent(p[0].substring(1, 2), k -> new ArrayList<>())
                    .add(new ResultMath.CourseResult(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2])));
            for (Map.Entry<String, List<ResultMath.CourseResult>> e : priorBySem.entrySet()) {
                terms.add(new ResultMath.TermIn("2025/2026#" + (Integer.parseInt(e.getKey()) + 1), "2025/2026", Integer.parseInt(e.getKey()) + 1, 100, e.getValue()));
            }
            List<ResultMath.CourseResult> now = new ArrayList<>();
            for (CourseRow c : courses.get(st.student())) {
                ResultMath.Graded g = ResultMath.grade(rules, c.ca(), c.exam(), c.examMax(), c.exam() == null ? "INCOMPLETE" : "SCORED", c.decision());
                assertThat(g.total()).as(c.student() + " " + c.course() + " total").isEqualTo(c.total());
                assertThat(g.grade()).as(c.student() + " " + c.course() + " grade").isEqualTo(c.grade());
                assertThat(g.point()).as(c.student() + " " + c.course() + " point").isEqualTo(c.point());
                // The same by integer arithmetic in hundredths.
                if (!"I".equals(c.grade())) assertThat(independentTotal(c)).as(c.student() + " " + c.course() + " integer total").isEqualTo(c.total());
                now.add(new ResultMath.CourseResult(c.course(), c.units(), g.point()));
                checkedCourses++;
            }
            terms.add(new ResultMath.TermIn("2026/2027#1", "2026/2027", 1, 200, now));
            List<ResultMath.TermOut> out = ResultMath.terms(terms, new BigDecimal("1.00"), 2);
            ResultMath.TermOut t = out.get(out.size() - 1);
            assertThat(t.units()).as(st.student() + " units").isEqualTo(st.units());
            assertThat(t.points()).as(st.student() + " points").isEqualTo(st.points());
            assertThat(t.gpa()).as(st.student() + " GPA").isEqualByComparingTo(st.gpa());
            assertThat(t.cgpa()).as(st.student() + " CGPA").isEqualByComparingTo(st.cgpa());
            assertThat(t.standing()).as(st.student() + " standing").isEqualTo(st.standing());
            assertThat(t.carryOversOutstanding()).as(st.student() + " carry-overs").containsExactlyInAnyOrderElementsOf(st.carry());
            // GPA and CGPA again from whole numbers: hundredths, half up.
            int pu = st.prior().stream().mapToInt(p -> Integer.parseInt(p[1])).sum();
            int pp = st.prior().stream().mapToInt(p -> Integer.parseInt(p[1]) * Integer.parseInt(p[2])).sum();
            assertThat(hundredths(st.points(), st.units())).as(st.student() + " integer GPA").isEqualTo(st.gpa().movePointRight(2).intValueExact());
            assertThat(hundredths(st.points() + pp, st.units() + pu)).as(st.student() + " integer CGPA").isEqualTo(st.cgpa().movePointRight(2).intValueExact());
        }
        assertThat(checkedCourses).isEqualTo(1400);
    }

    /** points ÷ units in hundredths, half up, with whole numbers only. */
    static long hundredths(long points, long units) {
        return units == 0 ? 0 : (200 * points + units) / (2 * units);
    }

    /** CA + exam scaled to 70, in hundredths, half up at each step, with whole numbers only. */
    static int independentTotal(CourseRow c) {
        long ca = c.ca().movePointRight(2).longValueExact();
        long exam = 0;
        if (c.exam() != null) {
            long raw = c.exam().movePointRight(2).longValueExact();
            long max = c.examMax().longValueExact();
            exam = max == 70 ? raw : (raw * 70 * 2 + max) / (2 * max);
        }
        long sum = ca + exam;
        return (int) ((sum + 50) / 100);
    }
}
