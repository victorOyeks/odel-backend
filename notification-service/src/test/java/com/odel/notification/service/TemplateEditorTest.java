package com.odel.notification.service;

import com.odel.common.ApiException;
import com.odel.notification.dto.TemplateDtos.TemplateIn;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateEditorTest {
    final Map<String, TemplateEditor.Row> defaults = new TreeMap<>(Map.of(
            "EMAIL", new TemplateEditor.Row("EMAIL", "New reply in {{course}}: {{thread}}", "Dear {{name}},\n{{author}} replied.\n{{url}}", null),
            "IN_APP", new TemplateEditor.Row("IN_APP", "New reply · {{thread}}", "{{author}}: {{body}}", null)));

    @Test
    void thePlaceholdersAreThoseOfEveryChannelOfTheDefault() {
        List<String> allowed = TemplateEditor.allowedPlaceholders(defaults);
        assertThat(allowed).contains("course", "thread", "name", "author", "url", "body", "universityName");
    }

    @Test
    void aKnownPlaceholderIsAccepted() {
        TemplateEditor.checkText(new TemplateIn("{{thread}} has a reply", "Hello {{name}}, {{author}} wrote: {{body}}"),
                TemplateEditor.allowedPlaceholders(defaults));
    }

    @Test
    void anUnknownPlaceholderIsRefusedAndTheMessageNamesTheGoodOnes() {
        assertThatThrownBy(() -> TemplateEditor.checkText(new TemplateIn("Reply", "Dear {{name}}, your matric {{matric}}"),
                TemplateEditor.allowedPlaceholders(defaults)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("{{matric}} is not available")
                .hasMessageContaining("{{name}}")
                .extracting(e -> ((ApiException) e).code()).isEqualTo("unknown_placeholder");
    }

    @Test
    void anEmptyBodyIsRefused() {
        ApiException refused = null;
        try {
            TemplateEditor.checkText(new TemplateIn("Subject", "  "), List.of("name"));
        } catch (ApiException e) {
            refused = e;
        }
        assertThat(refused).isNotNull();
        assertThat(refused.fields()).containsKey("body");
    }

    @Test
    void namesAndCategoryPatternsAreReadable() {
        assertThat(TemplateEditor.name("support.ticket_received")).isEqualTo("Support · ticket received");
        assertThat(TemplateEditor.keyPatterns("FORUM")).containsExactly("forum.%");
        assertThat(TemplateEditor.keyPatterns(null)).containsExactly("%");
    }
}
