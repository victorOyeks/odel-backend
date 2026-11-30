package com.odel.results.service;

import com.odel.results.dto.PeerDtos.Band;
import com.odel.results.dto.PeerDtos.DegreeClass;
import com.odel.results.dto.PeerDtos.Rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * The arithmetic of results, with no database: a course total and grade from the programme's rules, semester GPA, CGPA, standing
 * (probation, advised to withdraw), outstanding carry-overs and graduation. Missing scores are never counted as zero unless the lecturer
 * decided "absent without a reason".
 */
public final class ResultMath {
    private ResultMath() {}

    public static final String INCOMPLETE_GRADE = "I";

    /** A row worked out. exam is scaled to the exam weight. grade null = something missing (see missing / flag); "I" = incomplete. */
    public record Graded(BigDecimal ca, BigDecimal exam, Integer total, String grade, Integer point, List<String> missing, String flag) {
        public boolean complete() { return grade != null; }
        public boolean incomplete() { return INCOMPLETE_GRADE.equals(grade); }
        /** Counted in GPA: a real grade (not I, not missing). */
        public boolean counted() { return grade != null && point != null; }
    }

    /**
     * examRaw is the exam score out of examMax (exam-service's paper total), or null when there is no final exam score. examStatus explains a
     * missing exam (ABSENT, INCOMPLETE, MARKING …). decision: null, ABSENT (missing parts count 0) or INCOMPLETE (grade I).
     */
    public static Graded grade(Rules r, BigDecimal ca, BigDecimal examRaw, BigDecimal examMax, String examStatus, String decision) {
        BigDecimal exam = scaleExam(examRaw, examMax, r.examWeight());
        List<String> missing = new ArrayList<>();
        if (ca == null) missing.add("CA");
        if (exam == null) missing.add("EXAM");
        String flag = missing.isEmpty() ? null : flag(missing, examStatus);
        if (!missing.isEmpty() && "INCOMPLETE".equals(decision)) {
            return new Graded(ca, exam, null, INCOMPLETE_GRADE, null, missing, "Incomplete (I): absent with an approved reason");
        }
        if (!missing.isEmpty() && !"ABSENT".equals(decision)) return new Graded(ca, exam, null, null, null, missing, flag);
        BigDecimal c = ca == null ? BigDecimal.ZERO : ca;
        BigDecimal e = exam == null ? BigDecimal.ZERO : exam;
        int total = total(c.add(e), r.roundTotals());
        Band b = band(r.bands(), total);
        return new Graded(ca, exam, total, b == null ? null : b.grade(), b == null ? null : b.point(), missing,
                missing.isEmpty() ? null : "Absent without a reason: 0 for the " + (missing.size() == 2 ? "coursework and exam" : missing.get(0).equals("CA") ? "coursework" : "exam"));
    }

    static String flag(List<String> missing, String examStatus) {
        String examPart = switch (examStatus == null ? "NONE" : examStatus) {
            case "ABSENT" -> "Absent from the exam";
            case "MARKING", "AWAITING_THEORY" -> "Exam marking not complete";
            // B10: an online exam sitting waiting for the exam officer's review or the misconduct panel.
            case "HELD" -> "Exam held for a proctoring review";
            default -> "Exam score missing";
        };
        if (missing.size() == 2) return "No coursework · " + examPart.substring(0, 1).toLowerCase(Locale.ROOT) + examPart.substring(1);
        return missing.get(0).equals("CA") ? "No coursework" : examPart;
    }

    /** The exam score on the exam weight's scale (a 70-mark paper under 70% stays as it is). Two decimals, half up. */
    public static BigDecimal scaleExam(BigDecimal raw, BigDecimal max, int weight) {
        if (raw == null) return null;
        if (max == null || max.signum() <= 0 || max.compareTo(BigDecimal.valueOf(weight)) == 0) return plain(raw.setScale(2, RoundingMode.HALF_UP));
        return plain(raw.multiply(BigDecimal.valueOf(weight)).divide(max, 2, RoundingMode.HALF_UP));
    }

    /** 24.00 → 24, 17.50 → 17.5 (never 2E+1). */
    public static BigDecimal plain(BigDecimal v) {
        if (v == null) return null;
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    /** Rounded half up to a whole number when the rules say so; otherwise the whole part (69.5 stays in the 60–69 band). Kept within 0–100. */
    public static int total(BigDecimal sum, boolean round) {
        int t = sum.setScale(0, round ? RoundingMode.HALF_UP : RoundingMode.FLOOR).intValueExact();
        return Math.max(0, Math.min(100, t));
    }

    public static Band band(List<Band> bands, int total) {
        for (Band b : bands) if (b.from() <= total && total <= b.to()) return b;
        return null;
    }

    /** GPA = points ÷ units, two decimals, half up; 0.00 with no units. */
    public static BigDecimal gpa(long points, long units) {
        if (units <= 0) return new BigDecimal("0.00");
        return BigDecimal.valueOf(points).divide(BigDecimal.valueOf(units), 2, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ terms (semesters) and CGPA

    /** One course result in a semester: point null = incomplete (not counted). */
    public record CourseResult(String code, int units, Integer point) {}

    /** A semester, in order: key sorts chronologically ("2026/2027#1"). */
    public record TermIn(String key, String sessionName, int semesterNumber, Integer level, List<CourseResult> courses) {}

    public record TermOut(String key, String sessionName, int semesterNumber, Integer level, int units, int points, BigDecimal gpa,
                          int cumUnits, int cumPoints, BigDecimal cgpa, int unitsPassed, int cumUnitsPassed, int pending,
                          String standing, int probationStreak, List<String> carryOversOutstanding, List<String> failedHere) {}

    public static String key(String sessionName, int semesterNumber) {
        return sessionName + "#" + semesterNumber;
    }

    /**
     * Works out every semester in order: GPA over the semester's counted courses (an F counts with 0 points), CGPA over every counted
     * course to date (every attempt counts), units passed (point above 0), the standing after the semester and the carry-overs still
     * outstanding (failed and not passed since).
     */
    public static List<TermOut> terms(List<TermIn> in, BigDecimal probationBelow, int withdrawAfter) {
        List<TermIn> sorted = new ArrayList<>(in);
        sorted.sort(Comparator.comparing(TermIn::key));
        List<TermOut> out = new ArrayList<>();
        int cu = 0, cp = 0, cpass = 0, streak = 0;
        LinkedHashSet<String> outstanding = new LinkedHashSet<>();
        for (TermIn t : sorted) {
            int u = 0, p = 0, pass = 0, pending = 0;
            List<String> failed = new ArrayList<>();
            for (CourseResult c : t.courses()) {
                if (c.point() == null) { pending++; continue; }
                u += c.units();
                p += c.units() * c.point();
                if (c.point() > 0) {
                    pass += c.units();
                    outstanding.remove(c.code());
                } else {
                    failed.add(c.code());
                    outstanding.add(c.code());
                }
            }
            cu += u;
            cp += p;
            cpass += pass;
            BigDecimal cgpa = gpa(cp, cu);
            String standing = "GOOD";
            if (cu > 0 && probationBelow != null && cgpa.compareTo(probationBelow) < 0) {
                streak++;
                standing = withdrawAfter > 0 && streak >= withdrawAfter ? "WITHDRAW" : "PROBATION";
            } else if (cu > 0) {
                streak = 0;
            }
            out.add(new TermOut(t.key(), t.sessionName(), t.semesterNumber(), t.level(), u, p, gpa(p, u), cu, cp, cgpa, pass, cpass, pending,
                    standing, streak, List.copyOf(outstanding), failed));
        }
        return out;
    }

    // ------------------------------------------------------------------ graduation

    public record Graduation(String status, String degreeClass, List<String> reasons) {}

    /**
     * Only for a student at the programme's final level: eligible when the units passed reach the minimum (or, with none set, after the final
     * level's second semester), no carry-over is outstanding when the rules require it, nothing is incomplete, and the CGPA reaches the
     * lowest class. Null below the final level.
     */
    public static Graduation graduation(Integer level, int finalLevel, Integer minUnits, int semesterNumber, int cumUnitsPassed, BigDecimal cgpa,
                                        List<String> outstanding, int pendingIncomplete, boolean carryOverBeforeGraduating, List<DegreeClass> classes) {
        if (level == null || finalLevel <= 0 || level < finalLevel) return null;
        List<String> reasons = new ArrayList<>();
        if (minUnits != null && cumUnitsPassed < minUnits) reasons.add("Units passed " + cumUnitsPassed + " of " + minUnits);
        if (minUnits == null && semesterNumber != 2) reasons.add("The final level's second semester is still to come");
        if (carryOverBeforeGraduating && !outstanding.isEmpty()) {
            reasons.add(outstanding.size() + (outstanding.size() == 1 ? " carry-over" : " carry-overs") + " still outstanding (" + String.join(", ", outstanding) + ")");
        }
        if (pendingIncomplete > 0) reasons.add(pendingIncomplete + (pendingIncomplete == 1 ? " course is" : " courses are") + " incomplete");
        String cls = degreeClass(cgpa, classes);
        if (cls == null) reasons.add("CGPA " + cgpa + " is below the lowest class of degree");
        return new Graduation(reasons.isEmpty() ? "ELIGIBLE" : "NOT_ELIGIBLE", reasons.isEmpty() ? cls : null, reasons);
    }

    public static String degreeClass(BigDecimal cgpa, List<DegreeClass> classes) {
        if (classes == null) return null;
        List<DegreeClass> sorted = new ArrayList<>(classes);
        sorted.sort(Comparator.comparing(DegreeClass::from).reversed());
        for (DegreeClass c : sorted) if (cgpa.compareTo(c.from()) >= 0) return c.name();
        return null;
    }
}
