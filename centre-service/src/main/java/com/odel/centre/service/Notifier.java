package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.PeerDtos.*;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Email and the in-app bell through notification-service (templates in its changelog 015-centre-templates.sql). No SMS, no WhatsApp.
 * A failed hand-over is logged, never fatal; the email ids come back in order for delivery status.
 */
@Service
public class Notifier {
    public record To(UUID userId, String email, String name) {}

    private final PeerClient peers;

    public Notifier(PeerClient peers) {
        this.peers = peers;
    }

    public List<UUID> send(List<To> to, String template, Map<String, ?> vars, String link) {
        TenantLook look = peers.look();
        String portal = peers.portal();
        List<Message> out = new ArrayList<>(to.size());
        for (To t : to) {
            Map<String, Object> v = new HashMap<>(vars);
            v.put("name", t.name() == null ? "there" : t.name());
            v.put("url", portal + (link == null ? "" : link));
            out.add(new Message(t.userId(), t.email() == null || t.email().isBlank() ? null : t.email(), template, v, link, look));
        }
        return peers.sendAll(out);
    }
}
