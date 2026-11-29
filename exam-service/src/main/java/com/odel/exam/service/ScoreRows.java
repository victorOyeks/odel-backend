package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import org.springframework.http.HttpStatus;

import java.util.*;

/**
 * Paper exam scores (LX-03 … LX-04c): reads the score sheet, checks each row against the class list and the maximum, and lists the
 * registered students without a score. Pure: the class list and the university's matric numbers are passed in.
 */
public final class ScoreRows {
    private ScoreRows() {}

    public record Row(int row, String matricNumber, String fullName, String centre, UUID studentId, String raw, Double score, boolean absent,
                      String status, List<String> problems) {
        Row with(UUID sid, String name, String ctr, Double sc, boolean abs, String st, List<String> p) {
            return new Row(row, matricNumber, name, ctr, sid, raw, sc, abs, st, p);
        }
    }

    public record Missing(UUID studentId, String matricNumber, String fullName, String centre, String decision, Double score) {}

    public static String normMatric(String m) {
        return m == null ? "" : m.toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /** The rows of an uploaded sheet: matric number and score columns (name and centre optional). */
    public static List<Row> fromSheet(List<List<String>> sheet) {
        if (sheet.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "empty", "The file is empty. Download the score sheet and fill it in.");
        List<String> h = sheet.get(0);
        int matric = -1, score = -1, name = -1;
        for (int i = 0; i < h.size(); i++) {
            String c = h.get(i) == null ? "" : h.get(i).trim().toLowerCase(Locale.ROOT).replace("﻿", "").replaceAll("[\\s_.]+", " ").trim();
            if (matric < 0 && (c.equals("matric number") || c.equals("matric") || c.equals("matric no") || c.equals("matriculation number"))) matric = i;
            else if (score < 0 && (c.equals("score") || c.equals("exam score") || c.equals("mark") || c.equals("marks") || c.equals("exam"))) score = i;
            else if (name < 0 && (c.equals("full name") || c.equals("name") || c.equals("student"))) name = i;
        }
        if (matric < 0 || score < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_columns",
                "The first row must name the columns matric_number and score. Download the score sheet and use it.");
        List<Row> out = new ArrayList<>();
        for (int r = 1; r < sheet.size(); r++) {
            List<String> cells = sheet.get(r);
            if (cells.stream().allMatch(x -> x == null || x.isBlank())) continue;
            out.add(new Row(r + 1, get(cells, matric), name < 0 ? "" : get(cells, name), null, null, get(cells, score), null, false, null, List.of()));
        }
        if (out.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "empty", "The file has no scores under the header row.");
        if (out.size() > 20_000) throw new ApiException(HttpStatus.BAD_REQUEST, "too_many_rows", "The file has more than 20,000 rows. Split it.");
        return out;
    }

    private static String get(List<String> cells, int i) {
        return i < cells.size() && cells.get(i) != null ? cells.get(i).trim() : "";
    }

    /** Checks every row (skipped rows stay skipped). */
    public static List<Row> check(List<Row> rows, List<CourseStudent> classList, Set<String> universityMatrics, double max, String courseCode) {
        Map<String, CourseStudent> byMatric = new HashMap<>();
        for (CourseStudent s : classList) byMatric.put(normMatric(s.matricNumber()), s);
        Map<String, List<Integer>> seen = new HashMap<>();
        for (Row r : rows) if (!"SKIPPED".equals(r.status())) seen.computeIfAbsent(normMatric(r.matricNumber()), k -> new ArrayList<>()).add(r.row());
        List<Row> out = new ArrayList<>();
        for (Row r : rows) {
            if ("SKIPPED".equals(r.status())) {
                out.add(r);
                continue;
            }
            List<String> p = new ArrayList<>();
            String m = normMatric(r.matricNumber());
            CourseStudent s = byMatric.get(m);
            if (m.isEmpty()) p.add("No matric number");
            else if (s == null) p.add(universityMatrics.contains(m) ? "Not registered for " + courseCode + " this semester" : "No student with this matric number");
            List<Integer> dup = seen.getOrDefault(m, List.of());
            if (!m.isEmpty() && dup.size() > 1) {
                p.add("Appears " + (dup.size() == 2 ? "twice" : dup.size() + " times") + " (rows " + join(dup) + ")");
            }
            String raw = r.raw() == null ? "" : r.raw().trim();
            boolean absent = raw.equalsIgnoreCase("abs") || raw.equalsIgnoreCase("absent") || raw.equalsIgnoreCase("a");
            Double score = null;
            if (!absent) {
                if (raw.isEmpty()) p.add("No score (type the score, or ABS if absent)");
                else {
                    try {
                        score = Double.parseDouble(raw);
                        if (score < 0) p.add("Score is below 0");
                        else if (score > max) p.add("Score is above " + Labels.marks(max));
                        else if (Math.abs(score * 2 - Math.rint(score * 2)) > 1e-9) p.add("Scores are whole or half marks");
                    } catch (NumberFormatException e) {
                        p.add("Score “" + raw + "” is not a number");
                    }
                }
            }
            out.add(r.with(s == null ? null : s.studentId(), s == null ? r.fullName() : s.fullName(), s == null ? null : s.centreName(),
                    score, absent, p.isEmpty() ? "READY" : "NEEDS_FIXING", p));
        }
        return out;
    }

    /** Registered students with no ready row; earlier decisions are kept. */
    public static List<Missing> missing(List<Row> rows, List<CourseStudent> classList, Map<UUID, Missing> previous) {
        Set<UUID> covered = new HashSet<>();
        for (Row r : rows) if ("READY".equals(r.status()) && r.studentId() != null) covered.add(r.studentId());
        List<Missing> out = new ArrayList<>();
        for (CourseStudent s : classList.stream().sorted(Comparator.comparing(CourseStudent::matricNumber)).toList()) {
            if (covered.contains(s.studentId())) continue;
            Missing prev = previous.get(s.studentId());
            out.add(new Missing(s.studentId(), s.matricNumber(), s.fullName(), s.centreName(), prev == null ? null : prev.decision(),
                    prev == null ? null : prev.score()));
        }
        return out;
    }

    static String join(List<Integer> rows) {
        if (rows.size() == 2) return rows.get(0) + " and " + rows.get(1);
        StringJoiner j = new StringJoiner(", ");
        for (int i = 0; i < rows.size() - 1; i++) j.add(rows.get(i).toString());
        return j + " and " + rows.get(rows.size() - 1);
    }
}
