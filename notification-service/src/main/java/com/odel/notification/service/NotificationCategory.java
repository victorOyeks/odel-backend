package com.odel.notification.service;

import java.util.List;

/**
 * The rows of a person's notification settings (N-01). Each message template belongs to one category by the start of its key.
 * The bell always works; the email of a category can be turned off, except payments and sign-in/security, which always go.
 */
public enum NotificationCategory {
    LIVE_CLASSES("Live classes", "Reminders, new, moved and cancelled classes, and recordings", true, List.of("live.")),
    DEADLINES("Deadlines and assessments", "Quizzes, assignments, marks and extensions", true, List.of("assessment.")),
    ANNOUNCEMENTS("Announcements", "Course announcements and sessions at your study centre", true, List.of("content.", "centre.session_")),
    FORUM("Forum replies", "Replies in threads you follow, and notes from the moderators", true, List.of("forum.")),
    SUPPORT("Support tickets", "Replies, questions and changes on your tickets", true, List.of("support.")),
    RESULTS("Results, registration and exams", "Results, course registration, exam slips and changes", true,
            List.of("results.", "registration.", "exam.", "cbt.")),
    MESSAGES("Messages from your centre and facilitator", "Messages your coordinator, facilitator or the ODeL office send you", true,
            List.of("centre.message", "centre.change_")),
    PAYMENTS("Payments", "Receipts, refunds and reversals", false, List.of("payment.")),
    ACCOUNT("Sign-in and security", "Codes, password changes and your account", false, List.of("student.", "staff.", "console."));

    private final String label;
    private final String description;
    private final boolean emailCanBeTurnedOff;
    private final List<String> keyPrefixes;

    NotificationCategory(String label, String description, boolean emailCanBeTurnedOff, List<String> keyPrefixes) {
        this.label = label;
        this.description = description;
        this.emailCanBeTurnedOff = emailCanBeTurnedOff;
        this.keyPrefixes = keyPrefixes;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public boolean emailCanBeTurnedOff() {
        return emailCanBeTurnedOff;
    }

    public List<String> keyPrefixes() {
        return keyPrefixes;
    }

    /** The category of a template key. A key no category names counts as sign-in and security, so it is never silenced by mistake. */
    public static NotificationCategory forTemplate(String templateKey) {
        if (templateKey == null) {
            return ACCOUNT;
        }
        for (NotificationCategory category : values()) {
            for (String prefix : category.keyPrefixes) {
                if (templateKey.startsWith(prefix)) {
                    return category;
                }
            }
        }
        return ACCOUNT;
    }

    /** The category by its name, or null when there is none. */
    public static NotificationCategory find(String name) {
        if (name == null) {
            return null;
        }
        for (NotificationCategory category : values()) {
            if (category.name().equalsIgnoreCase(name.trim())) {
                return category;
            }
        }
        return null;
    }
}
