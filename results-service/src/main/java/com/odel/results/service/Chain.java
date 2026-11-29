package com.odel.results.service;

import java.util.List;

/** The approval chain's step kinds and their words. The default order is the owner's: HOD → faculty board → ODeL director → Senate. */
public final class Chain {
    private Chain() {}

    public static final List<String> KINDS = List.of("HOD", "FACULTY_BOARD", "DIRECTOR", "SENATE");
    public static final List<String> DEFAULT = KINDS;

    public static String label(String kind) {
        return switch (kind) {
            case "HOD" -> "Head of Department";
            case "FACULTY_BOARD" -> "Faculty board";
            case "DIRECTOR" -> "ODeL director";
            case "SENATE" -> "Senate";
            default -> kind;
        };
    }

    /** "With the HOD", "Waiting for Senate". */
    public static String with(String kind) {
        return switch (kind) {
            case "HOD" -> "With the HOD";
            case "FACULTY_BOARD" -> "With the faculty board";
            case "DIRECTOR" -> "With the ODeL director";
            case "SENATE" -> "Waiting for Senate";
            default -> kind;
        };
    }

    /** "the HOD", "the faculty board", "the ODeL director", "Senate". */
    public static String who(String kind) {
        return switch (kind) {
            case "HOD" -> "the HOD";
            case "FACULTY_BOARD" -> "the faculty board";
            case "DIRECTOR" -> "the ODeL director";
            case "SENATE" -> "Senate";
            default -> kind;
        };
    }

    /** Null when the steps are fine; else the message for fields.steps. */
    public static String check(List<String> steps) {
        if (steps == null || steps.isEmpty()) return "Choose at least one approval step.";
        if (steps.size() > 4) return "Choose at most four approval steps.";
        for (String s : steps) if (!KINDS.contains(s)) return s + " is not a step. Choose from HOD, FACULTY_BOARD, DIRECTOR and SENATE.";
        if (steps.stream().distinct().count() != steps.size()) return "Each step can appear only once.";
        if (steps.contains("SENATE") && !steps.get(steps.size() - 1).equals("SENATE")) return "Senate must be the last step.";
        return null;
    }
}
