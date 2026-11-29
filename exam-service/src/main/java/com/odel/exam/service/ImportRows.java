package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.Model.Option;
import org.springframework.http.HttpStatus;

import java.util.*;

/**
 * Question import (XO-04): reads the template's columns, turns each row into a question and lists its problems in plain English.
 * Pure: the bank's topics and the questions already in it are passed in.
 */
public final class ImportRows {
    private ImportRows() {}

    public static final String TEMPLATE_HEADER = "type,topic,difficulty,marks,question,option_a,option_b,option_c,option_d,option_e,option_f,answer,marking_guide";
    static final String LETTERS = "ABCDEF";

    /** One row of the report (kept as JSON on the import). */
    public record Row(int row, String status, String type, String topic, String difficulty, String marks, String text, List<String> options,
                      String answer, String markingGuide, List<String> problems) {
        public Row withStatus(String s, List<String> p) {
            return new Row(row, s, type, topic, difficulty, marks, text, options, answer, markingGuide, p);
        }
    }

    /** What the bank already holds: topic names, and each question's normalised text → its number. */
    public record BankView(Map<String, UUID> topicsByLowerName, List<String> topicNames, Map<String, Integer> existing) {}

    /** The checked row and, when ready, the question to add. */
    public record Checked(Row row, QuestionRules.Draft draft) {}

    public static List<Row> rows(List<List<String>> sheet) {
        if (sheet.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "empty", "The file is empty. Use the template and add your questions.");
        Map<String, Integer> col = new HashMap<>();
        List<String> header = sheet.get(0);
        for (int i = 0; i < header.size(); i++) {
            String h = header.get(i) == null ? "" : header.get(i).trim().toLowerCase(Locale.ROOT).replace(" ", "_").replace("﻿", "");
            String key = switch (h) {
                case "type", "question_type" -> "type";
                case "topic" -> "topic";
                case "difficulty", "level" -> "difficulty";
                case "marks", "mark", "points" -> "marks";
                case "question", "question_text", "text" -> "question";
                case "answer", "correct", "correct_answer", "answers" -> "answer";
                case "marking_guide", "guide", "mark_scheme", "marking_scheme" -> "guide";
                default -> h.matches("option_?[a-f]") ? "option_" + h.charAt(h.length() - 1) : h.matches("[a-f]") ? "option_" + h : null;
            };
            if (key != null && !col.containsKey(key)) col.put(key, i);
        }
        if (!col.containsKey("question") || !col.containsKey("type")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_columns",
                    "The first row must name the columns: " + TEMPLATE_HEADER + ". Download the template and copy your questions into it.");
        }
        List<Row> out = new ArrayList<>();
        for (int r = 1; r < sheet.size(); r++) {
            List<String> cells = sheet.get(r);
            if (cells.stream().allMatch(c -> c == null || c.isBlank())) continue;
            if (out.size() >= 2000) throw new ApiException(HttpStatus.BAD_REQUEST, "too_many_rows", "The file has more than 2,000 questions. Split it into smaller files.");
            List<String> options = new ArrayList<>();
            for (char c : "abcdef".toCharArray()) options.add(cell(cells, col.get("option_" + c)));
            while (!options.isEmpty() && options.get(options.size() - 1).isBlank()) options.remove(options.size() - 1);
            out.add(new Row(r + 1, null, cell(cells, col.get("type")), cell(cells, col.get("topic")), cell(cells, col.get("difficulty")),
                    cell(cells, col.get("marks")), cell(cells, col.get("question")), options, cell(cells, col.get("answer")),
                    cell(cells, col.get("guide")), List.of()));
        }
        if (out.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "empty", "The file has no questions under the header row.");
        return out;
    }

    private static String cell(List<String> cells, Integer i) {
        return i == null || i >= cells.size() || cells.get(i) == null ? "" : cells.get(i).trim();
    }

    /** Checks every row (SKIPPED rows stay skipped); duplicates inside the file point at the first row. */
    public static List<Checked> checkAll(List<Row> rows, BankView bank) {
        Map<String, Integer> firstRow = new HashMap<>();
        List<Checked> out = new ArrayList<>();
        for (Row r : rows) {
            if ("SKIPPED".equals(r.status()) || "ADDED".equals(r.status())) {
                out.add(new Checked(r, null));
                continue;
            }
            Checked c = check(r, bank);
            String n = QuestionRules.norm(r.text());
            if (!n.isEmpty()) {
                Integer first = firstRow.putIfAbsent(n, r.row());
                if (first != null) {
                    List<String> p = new ArrayList<>(c.row().problems());
                    p.add("Same as row " + first);
                    c = new Checked(c.row().withStatus("NEEDS_FIXING", p), null);
                }
            }
            out.add(c);
        }
        return out;
    }

    public static Checked check(Row r, BankView bank) {
        List<String> p = new ArrayList<>();
        String type = QuestionRules.parseType(r.type());
        if (r.text() == null || r.text().isBlank()) p.add("No question text");
        if (type == null) p.add(r.type() == null || r.type().isBlank() ? "No type (single, multiple, true/false or theory)"
                : "Type “" + r.type() + "” is not one of single, multiple, true/false or theory");
        UUID topicId = r.topic() == null ? null : bank.topicsByLowerName().get(r.topic().trim().toLowerCase(Locale.ROOT));
        if (r.topic() == null || r.topic().isBlank()) p.add("No topic");
        else if (topicId == null) {
            String near = QuestionRules.closest(r.topic(), bank.topicNames());
            p.add("Topic “" + r.topic() + "” is not in this bank" + (near == null ? " (add it in Bank settings first)" : " (did you mean “" + near + "”?)"));
        }
        String diff = QuestionRules.parseDifficulty(r.difficulty());
        if (diff == null) p.add(r.difficulty() == null || r.difficulty().isBlank() ? "No difficulty (easy, medium or hard)"
                : "Difficulty “" + r.difficulty() + "” is not easy, medium or hard");
        Double marks = null;
        if (r.marks() != null && !r.marks().isBlank()) {
            try {
                marks = Double.parseDouble(r.marks().trim());
            } catch (NumberFormatException e) {
                p.add("Marks “" + r.marks() + "” is not a number");
            }
        }
        List<Option> options = new ArrayList<>();
        List<GuidePoint> guide = List.of();
        if (type != null) {
            switch (type) {
                case "SINGLE", "MULTIPLE" -> {
                    Set<Integer> right = new TreeSet<>();
                    String a = r.answer() == null ? "" : r.answer().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
                    for (char ch : a.toCharArray()) {
                        int i = LETTERS.indexOf(ch);
                        if (i < 0 || i >= r.options().size() || r.options().get(i).isBlank()) p.add("Answer " + ch + " has no option");
                        else right.add(i);
                    }
                    if (a.isEmpty()) p.add("No correct answer selected");
                    for (int i = 0; i < r.options().size(); i++) {
                        if (!r.options().get(i).isBlank()) options.add(new Option(null, r.options().get(i), right.contains(i)));
                    }
                    if (marks == null) marks = 1.0;
                }
                case "TRUE_FALSE" -> {
                    String a = r.answer() == null ? "" : r.answer().trim().toLowerCase(Locale.ROOT);
                    boolean t = a.equals("true") || a.equals("t") || a.equals("yes"), f = a.equals("false") || a.equals("f") || a.equals("no");
                    if (!t && !f) p.add("No correct answer selected (True or False)");
                    options.add(new Option(null, "True", t));
                    options.add(new Option(null, "False", f));
                    if (marks == null) marks = 1.0;
                }
                case "THEORY" -> {
                    if (r.options().stream().anyMatch(o -> !o.isBlank())) p.add("Theory question has options (leave the option columns empty)");
                    if (marks == null) p.add("Theory question has no marks");
                    List<GuidePoint> g = QuestionRules.parseGuide(r.markingGuide());
                    if (g == null) p.add("Marking guide must read like “Push opening brackets (3); Check the top (4)”");
                    else guide = g;
                }
                default -> { }
            }
        }
        QuestionRules.Draft d = new QuestionRules.Draft(type, r.text(), "THEORY".equals(type) ? List.of() : options, marks, topicId, diff, guide);
        if (p.isEmpty()) {
            Map<String, String> f = QuestionRules.check(d, topicId != null);
            for (String m : f.values()) {
                String msg = m.endsWith(".") ? m.substring(0, m.length() - 1) : m;
                p.add(msg.equals("Mark the correct answer") ? "No correct answer selected" : msg);
            }
        }
        Integer existing = bank.existing().get(QuestionRules.norm(r.text()));
        if (existing != null && r.text() != null && !r.text().isBlank()) p.add("Same as question " + existing + " already in the bank");
        return p.isEmpty() ? new Checked(r.withStatus("READY", List.of()), d) : new Checked(r.withStatus("NEEDS_FIXING", p), null);
    }
}
