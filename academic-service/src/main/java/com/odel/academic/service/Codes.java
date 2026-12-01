package com.odel.academic.service;

import java.util.Locale;

/** Shapes of codes and how they are written. */
public final class Codes {
    private Codes() {}

    /** Programme codes: letters, digits and hyphens, for example BSC-CSC. */
    public static final String UNIT = "^[A-Z0-9][A-Z0-9-]{0,29}$";
    /** Faculty, department and centre codes: 2 to 6 letters, for example SCI or AKR. */
    public static final String LETTERS = "^[A-Z]{2,6}$";
    private static final String COURSE = "^([A-Z]{2,4})\\s*(\\d{3}[A-Z]?)$";

    public static String unit(String code) {
        return code == null ? null : code.trim().toUpperCase(Locale.ROOT);
    }

    /** "csc201", "CSC  201" → "CSC 201"; null when it is not a course code. */
    public static String course(String code) {
        if (code == null) return null;
        var m = java.util.regex.Pattern.compile(COURSE).matcher(code.trim().toUpperCase(Locale.ROOT));
        return m.matches() ? m.group(1) + " " + m.group(2) : null;
    }

    public static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** True when the text has at least one letter: a name, title or degree cannot be only numbers ("123455"). */
    public static boolean hasLetter(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
