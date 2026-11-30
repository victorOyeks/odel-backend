package com.odel.notification.dto;

import java.util.List;

/** Notification settings (N-01): one row per category; the bell is always on. */
public final class PreferenceDtos {
    private PreferenceDtos() {}

    public record Preference(
            String category,
            String label,
            String description,
            boolean inApp,
            boolean email,
            boolean canTurnOffEmail) {}

    public record Preferences(List<Preference> items, String note, String message) {}

    public record PreferenceIn(String category, Boolean email) {}
}
