package com.odel.exam.service;

import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.Model.Option;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The checks a question must pass, in the editor (XO-03) and on every import row (XO-04), with plain messages. */
public final class QuestionRules {
    private QuestionRules() {}

    public static final int MAX_TEXT = 4000;

    /** A question as typed or read from a file, before it is saved. Options carry only text and correct. */
    public record Draft(String type, String text, List<Option> options, Double marks, UUID topicId, String difficulty, List<GuidePoint> guide) {}

    public static String parseType(String raw) {
        if (raw == null) return null;
        String t = raw.trim().toLowerCase(Locale.ROOT).replace(" ", "").replace("-", "").replace("_", "");
        return switch (t) {
            case "single", "singleanswer", "singlechoice", "mcq", "objective", "multiplechoice" -> "SINGLE";
            case "multiple", "several", "severalanswers", "multipleanswer", "multipleanswers", "multiselect" -> "MULTIPLE";
            case "true/false", "truefalse", "tf", "t/f", "trueorfalse" -> "TRUE_FALSE";
            case "theory", "essay", "written", "longanswer" -> "THEORY";
            default -> null;
        };
    }

    public static String parseDifficulty(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "easy", "e", "1" -> "EASY";
            case "medium", "m", "2", "moderate" -> "MEDIUM";
            case "hard", "h", "3", "difficult" -> "HARD";
            default -> null;
        };
    }

    /** Lower case, letters and digits only: "Which traversal visits the root first?" and "which traversal visits the ROOT first" match. */
    public static String norm(String text) {
        if (text == null) return "";
        String n = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", "");
        return n.length() > 4000 ? n.substring(0, 4000) : n;
    }

    /** "Push opening brackets (3); Check the top matches (4)" → points; null when the text is not in that form. */
    public static List<GuidePoint> parseGuide(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<GuidePoint> out = new ArrayList<>();
        Pattern p = Pattern.compile("^(.*?)\\s*\\(\\s*(\\d+(?:\\.\\d+)?)\\s*(?:marks?)?\\s*\\)\\s*$", Pattern.CASE_INSENSITIVE);
        for (String part : raw.split("[;\\n]")) {
            if (part.isBlank()) continue;
            Matcher m = p.matcher(part.trim());
            if (!m.matches()) return null;
            out.add(new GuidePoint(m.group(1).trim(), Double.parseDouble(m.group(2))));
        }
        return out;
    }

    public static String guideText(List<GuidePoint> guide) {
        if (guide == null) return "";
        StringJoiner j = new StringJoiner("; ");
        for (GuidePoint g : guide) j.add(g.point() + " (" + Labels.marks(g.marks()) + ")");
        return j.toString();
    }

    /** Field → message for every problem; empty when the question can be saved. */
    public static Map<String, String> check(Draft d, boolean topicKnown) {
        Map<String, String> f = new LinkedHashMap<>();
        String text = d.text() == null ? "" : d.text().trim();
        if (d.type() == null) f.put("type", "Choose the type: single answer, several answers, true/false or theory.");
        if (text.length() < 3) f.put("text", "Type the question.");
        else if (text.length() > MAX_TEXT) f.put("text", "The question is over 4,000 characters. Shorten it.");
        if (d.difficulty() == null) f.put("difficulty", "Choose easy, medium or hard.");
        if (!topicKnown) f.put("topicId", "Choose a topic from the bank's topics.");
        if (d.type() == null) return f;
        List<Option> opts = d.options() == null ? List.of() : d.options().stream()
                .filter(o -> o.text() != null && !o.text().isBlank()).toList();
        long correct = opts.stream().filter(Option::correct).count();
        switch (d.type()) {
            case "SINGLE" -> {
                if (opts.size() < 2) f.put("options", "Give at least two options.");
                else if (opts.size() > 6) f.put("options", "Give at most six options.");
                else if (correct == 0) f.put("options", "Mark the correct answer.");
                else if (correct > 1) f.put("options", "A single-answer question has one correct answer. Make it a several-answers question, or untick one.");
            }
            case "MULTIPLE" -> {
                if (opts.size() < 3) f.put("options", "Give at least three options.");
                else if (opts.size() > 6) f.put("options", "Give at most six options.");
                else if (correct < 2) f.put("options", "Mark at least two correct answers, or make it a single-answer question.");
                else if (correct == opts.size()) f.put("options", "Not every option can be correct. Add a wrong one.");
            }
            case "TRUE_FALSE" -> {
                if (correct != 1) f.put("options", "Say whether the statement is true or false.");
            }
            case "THEORY" -> {
                if (!opts.isEmpty()) f.put("options", "A theory question has no options.");
            }
            default -> { }
        }
        if (!f.containsKey("options") && !"THEORY".equals(d.type())) {
            Set<String> seen = new HashSet<>();
            for (Option o : opts) if (!seen.add(o.text().trim().toLowerCase(Locale.ROOT))) {
                f.put("options", "Two options say the same thing: “" + o.text().trim() + "”.");
                break;
            }
            for (Option o : opts) if (o.text().length() > 1000) {
                f.put("options", "An option is over 1,000 characters. Shorten it.");
                break;
            }
        }
        Double marks = d.marks();
        if ("THEORY".equals(d.type())) {
            if (marks == null || marks <= 0) f.put("marks", "Give the marks for this theory question.");
            else if (marks > 100 || !half(marks)) f.put("marks", "Marks are 1 to 100 (halves allowed).");
            else if (d.guide() != null && !d.guide().isEmpty()) {
                double sum = d.guide().stream().mapToDouble(GuidePoint::marks).sum();
                if (Math.abs(sum - marks) > 1e-9) f.put("markingGuide", "The marking guide adds up to " + Labels.marks(sum)
                        + " but the question carries " + Labels.marks(marks) + ".");
                else if (d.guide().stream().anyMatch(g -> g.point() == null || g.point().isBlank())) f.put("markingGuide", "Describe every point of the marking guide.");
            }
        } else if (marks != null && (marks <= 0 || marks > 10 || !half(marks))) {
            f.put("marks", "An objective question carries 1 to 10 marks.");
        }
        return f;
    }

    private static boolean half(double v) {
        return Math.abs(v * 2 - Math.rint(v * 2)) < 1e-9;
    }

    /** The bank topic closest to what was typed ("Tree" → "Trees"), or null. */
    public static String closest(String typed, Collection<String> topics) {
        if (typed == null || typed.isBlank()) return null;
        String t = typed.trim().toLowerCase(Locale.ROOT);
        String best = null;
        int bestD = Integer.MAX_VALUE;
        for (String name : topics) {
            String n = name.toLowerCase(Locale.ROOT);
            int d = (n.startsWith(t) || t.startsWith(n)) ? Math.abs(n.length() - t.length()) : distance(t, n);
            if (d < bestD) {
                bestD = d;
                best = name;
            }
        }
        return best != null && bestD <= Math.max(2, t.length() / 3) ? best : null;
    }

    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[b.length()];
    }
}
