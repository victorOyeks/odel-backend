package com.odel.notification.dto;

import java.time.Instant;
import java.util.List;

/** The template editor (NT-01 list, NT-02 one message with its email and bell versions). */
public final class TemplateDtos {
    private TemplateDtos() {}

    public record TemplateRow(
            String key,
            String name,
            String category,
            String categoryLabel,
            List<String> channels,
            boolean customised,
            Instant updatedAt) {}

    public record ChannelView(
            String channel,
            String subject,
            String body,
            String defaultSubject,
            String defaultBody,
            boolean customised,
            Instant updatedAt) {}

    public record TemplateView(
            String key,
            String name,
            String category,
            String categoryLabel,
            List<ChannelView> channels,
            List<String> placeholders) {}

    public record TemplateIn(String subject, String body) {}

    public record Preview(String subject, String body) {}
}
