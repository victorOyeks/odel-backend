package com.odel.notification.service;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.notification.dto.PreferenceDtos.Preference;
import com.odel.notification.dto.PreferenceDtos.Preferences;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * Each person's choice of emails per category (N-01). No row means the email is on. The bell is always on.
 * Before sending, MessageService asks once per batch which of its people turned which emails off.
 */
@Service
public class PreferenceService {
    static final String NOTE = "The bell always shows every message. Sign-in, security and payment emails always come.";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PreferenceService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The person's settings, one row per category. */
    @Transactional(readOnly = true)
    public Preferences list(UUID userId) {
        UUID tenantId = TenantContext.require();
        Set<String> off = new HashSet<>(jdbc.queryForList(
                "select category from notification_preferences where tenant_id = ? and user_id = ? and email = false",
                String.class, tenantId, userId));
        List<Preference> items = new ArrayList<>();
        for (NotificationCategory category : NotificationCategory.values()) {
            boolean email = !category.emailCanBeTurnedOff() || !off.contains(category.name());
            items.add(new Preference(
                    category.name(),
                    category.label(),
                    category.description(),
                    true,
                    email,
                    category.emailCanBeTurnedOff()));
        }
        return new Preferences(items, NOTE, null);
    }

    /** Turns one category's email on or off. Payments and sign-in/security cannot be turned off. */
    @Transactional
    public Preferences set(UUID userId, String categoryName, Boolean email) {
        NotificationCategory category = NotificationCategory.find(categoryName);
        if (category == null || email == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a setting and whether its email is on.",
                    Map.of("category", "Use one of the categories from the settings list."));
        }
        if (!category.emailCanBeTurnedOff() && !email) {
            throw new ApiException(HttpStatus.CONFLICT, "cannot_turn_off", cannotTurnOff(category));
        }
        jdbc.update("""
                insert into notification_preferences (tenant_id, user_id, category, email, updated_at) values (?, ?, ?, ?, ?)
                on conflict (tenant_id, user_id, category) do update set email = excluded.email, updated_at = excluded.updated_at""",
                TenantContext.require(), userId, category.name(), email, Timestamp.from(clock.instant()));
        Preferences now = list(userId);
        String message = category.emailsName() + " are off";
        if (email) {
            message = category.emailsName() + " are on";
        }
        return new Preferences(now.items(), now.note(), message);
    }

    /**
     * Which emails these people turned off, as "userId|CATEGORY" (one query for the whole batch, so a send to thousands of
     * students never asks per person).
     */
    public Set<String> emailsTurnedOff(UUID tenantId, Collection<UUID> userIds) {
        Set<String> off = new HashSet<>();
        if (userIds.isEmpty()) {
            return off;
        }
        UUID[] ids = userIds.toArray(new UUID[0]);
        jdbc.query("select user_id, category from notification_preferences where tenant_id = ? and email = false and user_id = any (?)",
                row -> {
                    off.add(row.getObject("user_id", UUID.class) + "|" + row.getString("category"));
                },
                tenantId, ids);
        return off;
    }

    static String cannotTurnOff(NotificationCategory category) {
        if (category == NotificationCategory.PAYMENTS) {
            return "Payment emails always come: they are your receipts.";
        }
        return "Sign-in and security emails always come, so you know if someone else tries to use your account.";
    }
}
