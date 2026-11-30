package com.odel.academic.client;

import com.odel.academic.dto.PeerDtos.Staff;
import com.odel.academic.dto.PeerDtos.Tenant;
import com.odel.common.internal.InternalClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Messages through notification-service. */
@Component
public class NotificationClient {
    private static final Logger log = LoggerFactory.getLogger(NotificationClient.class);
    private final InternalClient internal;
    private final TenantClient tenants;

    public NotificationClient(InternalClient internal, TenantClient tenants) {
        this.internal = internal;
        this.tenants = tenants;
    }

    /** One email and bell item for one person (B11 bulk sends). */
    public record Message(UUID userId, String email, String templateKey, Map<String, Object> vars, String link, Map<String, Object> tenant) {}

    private record BulkRequest(List<Message> messages) {}

    /** The university's name and colour for the emails; the portal address for links. */
    public Map<String, Object> look() {
        Tenant t = tenants.current();
        Map<String, Object> look = new HashMap<>();
        look.put("name", t.name());
        look.put("shortName", t.shortName());
        look.put("primaryColor", t.primaryColor());
        return look;
    }

    public String portal() {
        String portal = tenants.current().portalUrl();
        if (portal == null) {
            return "";
        }
        return portal.replaceAll("/+$", "");
    }

    /** Queues many messages, 500 per call. A failure is logged, never fails the action that sends them. */
    public void sendAll(List<Message> messages) {
        try {
            for (int start = 0; start < messages.size(); start += 500) {
                int end = Math.min(messages.size(), start + 500);
                internal.post(InternalClient.Service.NOTIFICATION, "/internal/messages/bulk", new BulkRequest(messages.subList(start, end)), Map.class);
            }
        } catch (RuntimeException e) {
            log.warn("{} messages not queued: {}", messages.size(), e.getMessage());
        }
    }

    /** "You have been assigned" email and bell item (template staff.assigned). A failure is logged, never fails the save. */
    public void assigned(Staff s, String what, String sessionName) {
        try {
            Tenant t = tenants.current();
            internal.post(InternalClient.Service.NOTIFICATION, "/internal/messages", Map.of(
                    "userId", s.id(), "email", s.email(), "templateKey", "staff.assigned",
                    "vars", Map.of("fullName", s.fullName(), "what", what, "sessionName", sessionName,
                            "signInUrl", (t.portalUrl() == null ? "" : t.portalUrl()) + "/staff/sign-in",
                            "signInHow", t.staffSignInHow() == null ? "Sign in with your work account" : t.staffSignInHow()),
                    "link", "/staff",
                    "tenant", Map.of("name", t.name(), "shortName", t.shortName(), "primaryColor", t.primaryColor())), Map.class);
        } catch (RuntimeException e) {
            log.warn("Could not send the assignment message to {}: {}", s.id(), e.getMessage());
        }
    }
}
