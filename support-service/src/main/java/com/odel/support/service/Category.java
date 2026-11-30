package com.odel.support.service;

/** What a ticket or a help article is about (a fixed list; the design's "Ticket categories" page FQ-03 is not built). */
public enum Category {
    ACCOUNT("Signing in and my account"),
    PAYMENTS("Fees and payments"),
    REGISTRATION("Course registration"),
    CONTENT("Videos and course materials"),
    LIVE_CLASSES("Live classes"),
    EXAMS("Exams and CBT"),
    RESULTS("Results"),
    TECHNICAL("The app is not working"),
    OTHER("Something else");

    private final String label;

    Category(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** The category by its code, or null. */
    public static Category find(String code) {
        if (code == null) {
            return null;
        }
        for (Category category : values()) {
            if (category.name().equalsIgnoreCase(code.trim())) {
                return category;
            }
        }
        return null;
    }

    public static String labelOf(String code) {
        Category category = find(code);
        if (category == null) {
            return code;
        }
        return category.label();
    }
}
