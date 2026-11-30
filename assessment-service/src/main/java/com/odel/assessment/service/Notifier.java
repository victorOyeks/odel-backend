package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.PeerDtos.*;
import org.springframework.stereotype.Service;

import java.util.*;

/** Email and the in-app bell through notification-service (owner: no SMS, no WhatsApp). Failures are logged there, never fatal here. */
@Service
public class Notifier {
    private final PeerClient peers;

    public Notifier(PeerClient peers) {
        this.peers = peers;
    }

    /** One message to one student; vars get her first name and the portal link. */
    public record ToStudent(UUID studentId, UUID userId, String template, Map<String, Object> vars, String link) {}

    /** Sends to students in one batch (emails from the roster, read once). */
    public void toStudents(List<ToStudent> messages) {
        if (messages.isEmpty()) {
            return;
        }
        Map<UUID, StudentRef> roster = rosterOrEmpty();
        String portal = portal();
        TenantLook look = look();
        List<Message> out = new ArrayList<>();
        for (ToStudent message : messages) {
            if (message.userId() == null) {
                continue;
            }
            StudentRef student = roster.get(message.studentId());
            Map<String, Object> vars = new LinkedHashMap<>(message.vars());
            String email = null;
            String firstName = "";
            if (student != null) {
                email = student.email();
                firstName = student.firstName() == null ? student.fullName() : student.firstName();
            }
            vars.putIfAbsent("firstName", firstName);
            vars.putIfAbsent("name", firstName);
            vars.put("url", portal + message.link());
            out.add(new Message(message.userId(), email, message.template(), vars, message.link(), look));
        }
        peers.sendAll(out);
    }

    /** One message to a staff member (email and bell). */
    public void toStaff(UUID userId, String template, Map<String, Object> vars, String link) {
        if (userId == null) {
            return;
        }
        String email = null;
        String name = "";
        try {
            StaffView staff = peers.user(userId);
            if (staff != null) {
                email = staff.email();
                name = staff.fullName();
            }
        } catch (RuntimeException ignored) {
            // The bell still reaches them.
        }
        Map<String, Object> all = new LinkedHashMap<>(vars);
        all.putIfAbsent("name", name);
        all.put("url", portal() + link);
        peers.sendAll(List.of(new Message(userId, email, template, all, link, look())));
    }

    private Map<UUID, StudentRef> rosterOrEmpty() {
        try {
            return peers.roster();
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private String portal() {
        try {
            TenantView tenant = peers.tenant();
            if (tenant == null || tenant.portalUrl() == null) {
                return "";
            }
            return tenant.portalUrl().replaceAll("/+$", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    private TenantLook look() {
        try {
            TenantView tenant = peers.tenant();
            String colour = tenant.primaryColor() == null ? "#1A2368" : tenant.primaryColor();
            return new TenantLook(tenant.name(), tenant.shortName(), colour);
        } catch (RuntimeException e) {
            return new TenantLook("", "", "#1A2368");
        }
    }

    public static String studentLink(UUID assessmentId) {
        return "/assessments/" + assessmentId;
    }

    public static String staffLink(UUID assessmentId) {
        return "/staff/assessments/" + assessmentId;
    }
}
