package com.odel.support.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.Message;
import com.odel.support.dto.PeerDtos.TenantLook;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Email and the in-app bell through notification-service (templates in its changelog 017-support-templates.sql). No SMS, no
 * WhatsApp. One bulk call per batch; a failure is logged, never fatal. Messages for the platform team go out on the console.
 */
@Service
public class Notifier {
    /** Someone to tell; link is the page on their portal (the bell item and the email's link open it). */
    public record Recipient(UUID userId, String email, String name, String link) {}

    public record Notice(Recipient to, String template, Map<String, Object> vars) {}

    private final PeerClient peers;

    public Notifier(PeerClient peers) {
        this.peers = peers;
    }

    /** Sends in the current university. */
    public void send(List<Notice> notices) {
        if (notices.isEmpty()) {
            return;
        }
        TenantLook look = peers.look();
        String portal = peers.portal();
        List<Message> messages = new ArrayList<>(notices.size());
        for (Notice notice : notices) {
            Recipient to = notice.to();
            Map<String, Object> vars = new HashMap<>(notice.vars());
            String name = to.name();
            if (name == null) {
                name = "there";
            }
            vars.put("name", name);
            vars.put("url", portal + to.link());
            String email = to.email() == null || to.email().isBlank() ? null : to.email();
            messages.add(new Message(to.userId(), email, notice.template(), vars, to.link(), look));
        }
        peers.sendAll(messages);
    }

    /** Sends to the platform team (their accounts and bell live on the platform, not in a university). */
    public void sendOnPlatform(List<Notice> notices) {
        if (notices.isEmpty()) {
            return;
        }
        TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, () -> send(notices));
    }
}
