package com.odel.notification.service;

import com.odel.common.ApiException;
import com.odel.notification.dto.MessageDtos.Message;
import com.odel.notification.dto.MessageDtos.TenantLook;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PreferenceCheckTest {
    final TenantLook wesley = new TenantLook("Wesley University", "Wesley ODeL", "#1A2368");
    final UUID adeola = UUID.randomUUID();

    Message to(UUID userId, String templateKey) {
        return new Message(userId, "adeola@students.test", templateKey, Map.of(), "/", wesley);
    }

    @Test
    void everyTemplateKeyHasACategory() {
        assertThat(NotificationCategory.forTemplate("forum.reply")).isEqualTo(NotificationCategory.FORUM);
        assertThat(NotificationCategory.forTemplate("support.ticket_reply")).isEqualTo(NotificationCategory.SUPPORT);
        assertThat(NotificationCategory.forTemplate("live.reminder_day")).isEqualTo(NotificationCategory.LIVE_CLASSES);
        assertThat(NotificationCategory.forTemplate("centre.message")).isEqualTo(NotificationCategory.MESSAGES);
        assertThat(NotificationCategory.forTemplate("centre.session_added")).isEqualTo(NotificationCategory.ANNOUNCEMENTS);
        assertThat(NotificationCategory.forTemplate("cbt.slot_moved")).isEqualTo(NotificationCategory.RESULTS);
        assertThat(NotificationCategory.forTemplate("payment.receipt")).isEqualTo(NotificationCategory.PAYMENTS);
        assertThat(NotificationCategory.forTemplate("student.password_reset_code")).isEqualTo(NotificationCategory.ACCOUNT);
        // A key nobody listed is treated as security: it is never silenced by a setting.
        assertThat(NotificationCategory.forTemplate("something.new")).isEqualTo(NotificationCategory.ACCOUNT);
    }

    @Test
    void anEmailTurnedOffIsNotSentButOthersAre() {
        Set<String> off = Set.of(adeola + "|FORUM");
        assertThat(MessageService.emailTurnedOff(to(adeola, "forum.reply"), off)).isTrue();
        assertThat(MessageService.emailTurnedOff(to(adeola, "support.ticket_reply"), off)).isFalse();
        assertThat(MessageService.emailTurnedOff(to(UUID.randomUUID(), "forum.reply"), off)).isFalse();
        // Someone without an account always gets the email.
        assertThat(MessageService.emailTurnedOff(to(null, "forum.reply"), off)).isFalse();
    }

    @Test
    void paymentAndSecurityEmailsAlwaysGo() {
        // Even a stored "off" (it cannot be set, but a stray row) never stops them.
        Set<String> off = Set.of(adeola + "|PAYMENTS", adeola + "|ACCOUNT");
        assertThat(MessageService.emailTurnedOff(to(adeola, "payment.receipt"), off)).isFalse();
        assertThat(MessageService.emailTurnedOff(to(adeola, "student.password_reset_code"), off)).isFalse();
    }

    @Test
    void turningOffPaymentOrSecurityEmailsIsRefused() {
        PreferenceService service = new PreferenceService(null, Clock.systemUTC());
        assertThatThrownBy(() -> service.set(adeola, "PAYMENTS", false))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("receipts")
                .extracting(e -> ((ApiException) e).code()).isEqualTo("cannot_turn_off");
        assertThatThrownBy(() -> service.set(adeola, "ACCOUNT", false))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("cannot_turn_off");
        assertThatThrownBy(() -> service.set(adeola, "NOT_A_THING", false))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("invalid");
    }
}
