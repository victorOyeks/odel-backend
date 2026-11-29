package com.odel.results.dto;

import java.util.List;

/** Requests and responses: the approval chain (settings). */
public final class SettingsDtos {
    private SettingsDtos() {}

    public record StepRef(String kind, String label) {}

    public record SettingsView(List<StepRef> steps, List<String> available, List<String> senateRecorders, String publisher, String portalMode) {}

    public record SettingsIn(List<String> steps) {}
}
