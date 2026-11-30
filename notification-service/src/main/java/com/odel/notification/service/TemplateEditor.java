package com.odel.notification.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.notification.dto.TemplateDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * The ODeL admin's template editor (NT-01, NT-02): the university's own copy of an email or bell template over the platform
 * default. Only the placeholders the default uses may be used (a sender never passes anything else, so an unknown one would stop the
 * message going out). Reset removes the university's copy.
 */
@Service
public class TemplateEditor {
    static final List<String> CHANNELS = List.of("EMAIL", "IN_APP");
    static final Map<String, String> SAMPLES = samples();

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;

    public TemplateEditor(JdbcTemplate jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    record Row(String channel, String subject, String body, Instant updatedAt) {}

    /** Every template key with an email or bell template, a page at a time, filtered in the database. */
    @Transactional(readOnly = true)
    public PageResponse<TemplateRow> list(String q, String categoryName, int page, int size) {
        UUID tenantId = TenantContext.require();
        int pageNumber = Math.max(0, page);
        int pageSize = Math.min(100, Math.max(1, size));
        String search = q == null || q.isBlank() ? "%" : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
        String[] patterns = keyPatterns(categoryName);
        Long total = jdbc.queryForObject("""
                select count(distinct key) from message_templates
                where tenant_id = ? and channel in ('EMAIL', 'IN_APP') and lower(key) like ? and key like any (?)""",
                Long.class, TenantContext.PLATFORM_TENANT_ID, search, patterns);
        List<String> keys = jdbc.queryForList("""
                select key from message_templates
                where tenant_id = ? and channel in ('EMAIL', 'IN_APP') and lower(key) like ? and key like any (?)
                group by key order by key limit ? offset ?""",
                String.class, TenantContext.PLATFORM_TENANT_ID, search, patterns, pageSize, pageNumber * pageSize);
        Map<String, List<String>> channels = channelsOf(keys);
        Map<String, Instant> customised = customisedAt(tenantId, keys);
        List<TemplateRow> items = new ArrayList<>();
        for (String key : keys) {
            NotificationCategory category = NotificationCategory.forTemplate(key);
            items.add(new TemplateRow(
                    key,
                    name(key),
                    category.name(),
                    category.label(),
                    channels.getOrDefault(key, List.of()),
                    customised.containsKey(key),
                    customised.get(key)));
        }
        return new PageResponse<>(items, pageNumber, pageSize, total == null ? 0 : total);
    }

    /** One template: each channel's text (the university's copy or the default), the default beside it, and its placeholders. */
    @Transactional(readOnly = true)
    public TemplateView get(String key) {
        UUID tenantId = TenantContext.require();
        Map<String, Row> defaults = rows(TenantContext.PLATFORM_TENANT_ID, key);
        if (defaults.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "There is no message called " + key + ".");
        }
        Map<String, Row> own = rows(tenantId, key);
        List<ChannelView> channels = new ArrayList<>();
        for (String channel : CHANNELS) {
            Row standard = defaults.get(channel);
            if (standard == null) {
                continue;
            }
            Row mine = own.get(channel);
            Row shown = mine == null ? standard : mine;
            channels.add(new ChannelView(
                    channel,
                    shown.subject(),
                    shown.body(),
                    standard.subject(),
                    standard.body(),
                    mine != null,
                    mine == null ? null : mine.updatedAt()));
        }
        NotificationCategory category = NotificationCategory.forTemplate(key);
        return new TemplateView(key, name(key), category.name(), category.label(), channels, allowedPlaceholders(defaults));
    }

    /** Saves the university's copy of one channel. Returns the template as it is now. */
    @Transactional
    public TemplateView save(String key, String channel, TemplateIn in, AuditService.Actor actor) {
        UUID tenantId = TenantContext.require();
        Map<String, Row> defaults = defaultsFor(key, channel);
        checkText(in, allowedPlaceholders(defaults));
        jdbc.update("""
                insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values (?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, key, channel) do update set subject = excluded.subject, body = excluded.body, updated_at = excluded.updated_at""",
                UUID.randomUUID(), tenantId, key, channel, in.subject().trim(), in.body().trim(), Timestamp.from(clock.instant()));
        audit.record(new AuditService.Entry(tenantId, actor, "TEMPLATE_CHANGED", "MESSAGE_TEMPLATE", null,
                name(key) + " (" + channelLabel(channel) + ") changed", null, Map.of("key", key, "channel", channel)));
        return get(key);
    }

    /** The text filled in with sample data, after the same checks as saving. */
    @Transactional(readOnly = true)
    public Preview preview(String key, String channel, TemplateIn in) {
        Map<String, Row> defaults = defaultsFor(key, channel);
        checkText(in, allowedPlaceholders(defaults));
        Map<String, Object> sample = new HashMap<>();
        for (String placeholder : allowedPlaceholders(defaults)) {
            sample.put(placeholder, SAMPLES.getOrDefault(placeholder, "[" + placeholder + "]"));
        }
        return new Preview(Templates.render(in.subject(), sample), Templates.render(in.body(), sample));
    }

    /** Removes the university's copy: the default applies again. */
    @Transactional
    public TemplateView reset(String key, String channel, AuditService.Actor actor) {
        UUID tenantId = TenantContext.require();
        defaultsFor(key, channel);
        jdbc.update("delete from message_templates where tenant_id = ? and key = ? and channel = ?", tenantId, key, channel);
        audit.record(new AuditService.Entry(tenantId, actor, "TEMPLATE_RESET", "MESSAGE_TEMPLATE", null,
                name(key) + " (" + channelLabel(channel) + ") back to the default", null, Map.of("key", key, "channel", channel)));
        return get(key);
    }

    // ------------------------------------------------------------------ checks

    private Map<String, Row> defaultsFor(String key, String channel) {
        if (!CHANNELS.contains(channel)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "Only the email and bell versions of a message can be edited.");
        }
        Map<String, Row> defaults = rows(TenantContext.PLATFORM_TENANT_ID, key);
        if (!defaults.containsKey(channel)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "This message has no " + channelLabel(channel) + " version.");
        }
        return defaults;
    }

    /** Subject and body are required; every placeholder must be one the default uses. */
    static void checkText(TemplateIn in, List<String> allowed) {
        Map<String, String> fields = new LinkedHashMap<>();
        String subject = in == null || in.subject() == null ? "" : in.subject().trim();
        String body = in == null || in.body() == null ? "" : in.body().trim();
        if (subject.isEmpty() || subject.length() > 300) {
            fields.put("subject", "Write a subject (or bell title) of up to 300 characters.");
        }
        if (body.isEmpty() || body.length() > 10_000) {
            fields.put("body", "Write the message (up to 10,000 characters).");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the message.", fields);
        }
        String unknownInSubject = firstUnknown(Templates.placeholders(subject), allowed);
        String unknownInBody = firstUnknown(Templates.placeholders(body), allowed);
        if (unknownInSubject != null) {
            fields.put("subject", unknownMessage(unknownInSubject, allowed));
        }
        if (unknownInBody != null) {
            fields.put("body", unknownMessage(unknownInBody, allowed));
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "unknown_placeholder", fields.values().iterator().next(), fields);
        }
    }

    private static String firstUnknown(List<String> used, List<String> allowed) {
        for (String placeholder : used) {
            if (!allowed.contains(placeholder)) {
                return placeholder;
            }
        }
        return null;
    }

    private static String unknownMessage(String placeholder, List<String> allowed) {
        List<String> shown = new ArrayList<>();
        for (String name : allowed) {
            shown.add("{{" + name + "}}");
        }
        return "{{" + placeholder + "}} is not available in this message. Use one of: " + String.join(", ", shown) + ".";
    }

    /** The placeholders of every channel of the default, plus the university's name, which is always there. */
    static List<String> allowedPlaceholders(Map<String, Row> defaults) {
        List<String> allowed = new ArrayList<>();
        for (Row row : defaults.values()) {
            for (String name : Templates.placeholders(row.subject())) {
                if (!allowed.contains(name)) {
                    allowed.add(name);
                }
            }
            for (String name : Templates.placeholders(row.body())) {
                if (!allowed.contains(name)) {
                    allowed.add(name);
                }
            }
        }
        if (!allowed.contains("universityName")) {
            allowed.add("universityName");
        }
        return allowed;
    }

    // ------------------------------------------------------------------ reading

    private Map<String, Row> rows(UUID tenantId, String key) {
        Map<String, Row> byChannel = new TreeMap<>();
        jdbc.query("select channel, subject, body, updated_at from message_templates where tenant_id = ? and key = ?",
                row -> {
                    Timestamp updated = row.getTimestamp("updated_at");
                    Row found = new Row(row.getString("channel"), row.getString("subject"), row.getString("body"), updated == null ? null : updated.toInstant());
                    byChannel.put(found.channel(), found);
                },
                tenantId, key);
        return byChannel;
    }

    private Map<String, List<String>> channelsOf(List<String> keys) {
        Map<String, List<String>> channels = new HashMap<>();
        if (keys.isEmpty()) {
            return channels;
        }
        jdbc.query("select key, channel from message_templates where tenant_id = ? and channel in ('EMAIL', 'IN_APP') and key = any (?) order by key, channel",
                row -> {
                    channels.computeIfAbsent(row.getString("key"), key -> new ArrayList<>()).add(row.getString("channel"));
                },
                TenantContext.PLATFORM_TENANT_ID, keys.toArray(new String[0]));
        return channels;
    }

    private Map<String, Instant> customisedAt(UUID tenantId, List<String> keys) {
        Map<String, Instant> customised = new HashMap<>();
        if (keys.isEmpty()) {
            return customised;
        }
        jdbc.query("select key, max(updated_at) as updated_at from message_templates where tenant_id = ? and key = any (?) group by key",
                row -> {
                    customised.put(row.getString("key"), row.getTimestamp("updated_at").toInstant());
                },
                tenantId, keys.toArray(new String[0]));
        return customised;
    }

    static String channelLabel(String channel) {
        if (channel.equals("EMAIL")) {
            return "email";
        }
        return "bell";
    }

    /** LIKE patterns for a category ("forum.%"), or every key. */
    static String[] keyPatterns(String categoryName) {
        NotificationCategory category = NotificationCategory.find(categoryName);
        if (category == null) {
            return new String[]{"%"};
        }
        List<String> patterns = new ArrayList<>();
        for (String prefix : category.keyPrefixes()) {
            patterns.add(prefix + "%");
        }
        return patterns.toArray(new String[0]);
    }

    /** "support.ticket_received" → "Support · ticket received". */
    static String name(String key) {
        int dot = key.indexOf('.');
        if (dot < 0) {
            return key;
        }
        String area = key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1, dot);
        String what = key.substring(dot + 1).replace('_', ' ');
        return area + " · " + what;
    }

    private static Map<String, String> samples() {
        Map<String, String> samples = new HashMap<>();
        samples.put("name", "Adeola");
        samples.put("fullName", "Adeola Okafor");
        samples.put("firstName", "Adeola");
        samples.put("universityName", "Wesley University");
        samples.put("url", "https://wesley.odel.ng/help/tickets");
        samples.put("ticket", "TK-2047");
        samples.put("subject", "Videos will not play since the update");
        samples.put("level", "the ODeL office");
        samples.put("who", "Mrs Bisi Ade at Akure Study Centre");
        samples.put("body", "Found it: the 1.4.2 update broke playback on some phones. Update to 1.4.3 from the Play Store.");
        samples.put("note", "Please check the student's payment reference first.");
        samples.put("replyBy", "Tue 23 Feb");
        samples.put("hoursLeft", "6");
        samples.put("course", "CSC 201");
        samples.put("courseCode", "CSC 201");
        samples.put("thread", "Why does my delete fail on the last node?");
        samples.put("author", "Dr Funmi Bello");
        samples.put("centre", "Akure Study Centre");
        samples.put("sender", "Mr Dele Ojo");
        samples.put("senderRole", "Facilitator");
        samples.put("session", "MTH 211 tutorial");
        samples.put("when", "Sat 13 Feb · 10:00 am");
        samples.put("room", "Room 1");
        samples.put("reason", "Shares assignment answers");
        samples.put("amount", "₦15,000");
        samples.put("reference", "WU-PF-88213");
        samples.put("matricNumber", "WU/ODL/24/0153");
        samples.put("code", "482913");
        return samples;
    }
}
