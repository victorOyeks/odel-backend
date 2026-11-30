package com.odel.notification.service;

import com.odel.notification.dto.MessageDtos.Message;
import com.odel.notification.dto.MessageDtos.TenantLook;
import com.odel.notification.entity.Notification;
import com.odel.notification.entity.PushToken;
import com.odel.notification.repository.NotificationRepository;
import com.odel.notification.repository.PushTokenRepository;
import com.odel.notification.service.jobs.EmailJob;
import com.odel.notification.service.jobs.JobService;
import com.odel.notification.service.jobs.PushJob;
import com.odel.common.tenancy.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * One way to tell people things: email, the in-app bell and push, all from templates.
 * No SMS or WhatsApp (owner's decision, 24 Nov 2026). Email and push are sent by the worker.
 * A person who turned a category's email off (notification settings, B9) still gets the bell item; the email is recorded as SKIPPED.
 */
@Service
public class MessageService {
    static final String TURNED_OFF = "Not sent: turned off in notification settings";

    private final Templates templates;
    private final JdbcTemplate jdbc;
    private final JobService jobs;
    private final NotificationRepository notifications;
    private final PushTokenRepository pushTokens;
    private final PreferenceService preferences;
    private final Clock clock;

    public MessageService(Templates templates, JdbcTemplate jdbc, JobService jobs, NotificationRepository notifications,
                          PushTokenRepository pushTokens, PreferenceService preferences, Clock clock) {
        this.templates = templates;
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.notifications = notifications;
        this.pushTokens = pushTokens;
        this.preferences = preferences;
        this.clock = clock;
    }

    /** Runs in the current tenant. Returns the email's outbound id, or null when there is no email template. */
    @Transactional
    public UUID send(Message message) {
        return sendAll(List.of(message)).get(0);
    }

    /** Many messages in one transaction (welcome emails to a whole intake). Returns each email's id, in order. */
    @Transactional
    public List<UUID> sendAll(List<Message> messages) {
        UUID tenantId = TenantContext.require();
        Set<String> emailsOff = preferences.emailsTurnedOff(tenantId, userIdsOf(messages));
        Map<String, Optional<Templates.Template>> templatesSeen = new HashMap<>();
        List<UUID> emailIds = new ArrayList<>(messages.size());
        for (Message message : messages) {
            Map<String, Object> vars = new HashMap<>(message.vars());
            vars.putIfAbsent("universityName", message.tenant().name());
            emailIds.add(queueEmail(tenantId, message, vars, emailsOff, templatesSeen));
            addBellItem(tenantId, message, vars, templatesSeen);
            queuePushes(tenantId, message, vars, templatesSeen);
        }
        return emailIds;
    }

    private static Set<UUID> userIdsOf(List<Message> messages) {
        Set<UUID> ids = new HashSet<>();
        for (Message message : messages) {
            if (message.userId() != null) {
                ids.add(message.userId());
            }
        }
        return ids;
    }

    /** A template looked up once per batch, not once per person. */
    private Optional<Templates.Template> template(UUID tenantId, String key, Templates.Channel channel,
                                                  Map<String, Optional<Templates.Template>> seen) {
        String cacheKey = key + "|" + channel;
        Optional<Templates.Template> found = seen.get(cacheKey);
        if (found == null) {
            found = templates.find(tenantId, key, channel);
            seen.put(cacheKey, found);
        }
        return found;
    }

    private UUID queueEmail(UUID tenantId, Message message, Map<String, Object> vars, Set<String> emailsOff,
                            Map<String, Optional<Templates.Template>> seen) {
        Optional<Templates.Template> email = template(tenantId, message.templateKey(), Templates.Channel.EMAIL, seen);
        if (email.isEmpty() || message.email() == null) {
            return null;
        }
        String subject = Templates.render(email.get().subject(), vars);
        String body = Templates.render(email.get().body(), vars);
        boolean turnedOff = emailTurnedOff(message, emailsOff);
        UUID emailId = UUID.randomUUID();
        TenantLook tenant = message.tenant();
        jdbc.update("""
                insert into outbound_messages (id, tenant_id, user_id, channel, template_key, to_address, from_name, subject, body, html_body,
                    status, last_error, created_at, attachments)
                values (?, ?, ?, 'EMAIL', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""",
                emailId, tenantId, message.userId(), message.templateKey(), message.email(), tenant.shortName(), subject, body,
                html(tenant, subject, body),
                turnedOff ? "SKIPPED" : "QUEUED",
                turnedOff ? TURNED_OFF : null,
                Timestamp.from(clock.instant()),
                attachmentsJson(message));
        if (!turnedOff) {
            jobs.enqueue(EmailJob.TYPE, Map.of("id", emailId.toString()));
        }
        return emailId;
    }

    /** True when the person turned this kind of email off (never for payments or sign-in and security). */
    static boolean emailTurnedOff(Message message, Set<String> emailsOff) {
        if (message.userId() == null) {
            return false;
        }
        NotificationCategory category = NotificationCategory.forTemplate(message.templateKey());
        if (!category.emailCanBeTurnedOff()) {
            return false;
        }
        return emailsOff.contains(message.userId() + "|" + category.name());
    }

    private void addBellItem(UUID tenantId, Message message, Map<String, Object> vars, Map<String, Optional<Templates.Template>> seen) {
        if (message.userId() == null) {
            return;
        }
        Optional<Templates.Template> bell = template(tenantId, message.templateKey(), Templates.Channel.IN_APP, seen);
        if (bell.isEmpty()) {
            return;
        }
        Notification item = new Notification();
        item.setId(UUID.randomUUID());
        item.setUserId(message.userId());
        item.setType(message.templateKey());
        item.setTitle(Templates.render(bell.get().subject(), vars));
        item.setBody(Templates.render(bell.get().body(), vars));
        item.setLink(message.link());
        item.setCreatedAt(clock.instant());
        notifications.save(item);
    }

    private void queuePushes(UUID tenantId, Message message, Map<String, Object> vars, Map<String, Optional<Templates.Template>> seen) {
        if (message.userId() == null) {
            return;
        }
        Optional<Templates.Template> push = template(tenantId, message.templateKey(), Templates.Channel.PUSH, seen);
        if (push.isEmpty()) {
            return;
        }
        String link = message.link() == null ? "" : message.link();
        for (PushToken token : pushTokens.findByUserId(message.userId())) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    insert into outbound_messages (id, tenant_id, user_id, channel, template_key, to_address, subject, body, status, created_at)
                    values (?, ?, ?, 'PUSH', ?, ?, ?, ?, 'QUEUED', ?)""",
                    id, tenantId, message.userId(), message.templateKey(), token.getToken(), Templates.render(push.get().subject(), vars),
                    Templates.render(push.get().body(), vars), Timestamp.from(clock.instant()));
            jobs.enqueue(PushJob.TYPE, Map.of("id", id.toString(), "link", link));
        }
    }

    private String attachmentsJson(Message m) {
        if (m.attachments() == null || m.attachments().isEmpty()) return null;
        long total = 0;
        for (var a : m.attachments()) {
            if (a.fileName() == null || a.base64() == null) throw com.odel.common.ApiException.badRequest("bad_attachment", "An attachment needs a file name and content.");
            total += a.base64().length();
        }
        if (total > 2_800_000) throw com.odel.common.ApiException.badRequest("attachment_too_large", "Attachments may be at most 2 MB in all.");
        try {
            return JSON.writeValueAsString(m.attachments());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /** A plain, light email in the university's colour: readable on any phone, no images to download. */
    static String html(TenantLook tenant, String subject, String text) {
        String body = HtmlUtils.htmlEscape(text)
                .replaceAll("(https?://[^\\s<]+)", "<a href=\"$1\" style=\"color:" + tenant.primaryColor() + "\">$1</a>")
                .replace("\n\n", "</p><p>").replace("\n", "<br>");
        return """
                <!doctype html><html><body style="margin:0;background:#f4f4f6;font-family:Arial,sans-serif;color:#1d1d24">
                <div style="max-width:560px;margin:0 auto;background:#fff">
                <div style="background:%s;color:#fff;padding:16px 24px;font-size:16px;font-weight:bold">%s</div>
                <div style="padding:8px 24px 24px;font-size:15px;line-height:1.5"><p>%s</p></div></div></body></html>"""
                .formatted(tenant.primaryColor(), HtmlUtils.htmlEscape(tenant.name()), body);
    }
}
