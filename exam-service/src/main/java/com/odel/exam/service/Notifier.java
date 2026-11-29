package com.odel.exam.service;

import com.odel.common.internal.InternalClient;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.PeerDtos.*;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Messages to staff through notification-service (email and bell; never SMS or WhatsApp). Links open the staff web app. */
@Service
public class Notifier {
    private final PeerClient peers;
    private final InternalClient internal;

    public Notifier(PeerClient peers, InternalClient internal) {
        this.peers = peers;
        this.internal = internal;
    }

    public static String bankLink(UUID bankId) {
        return "/staff/exams/banks/" + bankId;
    }

    public static String examLink(UUID examId) {
        return "/staff/exams/" + examId;
    }

    public static String markingLink(UUID examId) {
        return "/staff/exams/" + examId + "/marking";
    }

    public static String scoresLink(UUID examId) {
        return "/staff/exams/" + examId + "/scores";
    }

    /** One message to a staff member; a failure is logged by the client, never fatal. */
    public boolean toStaff(UUID userId, String template, Map<String, ?> extra, String link) {
        if (userId == null) return false;
        String email = null, name = null;
        try {
            StaffView s = peers.user(userId);
            email = s == null ? null : s.email();
            name = s == null ? null : s.fullName();
        } catch (RuntimeException ignored) { }
        Map<String, Object> v = new LinkedHashMap<>();
        if (extra != null) v.putAll(extra);
        v.putIfAbsent("name", name == null ? "" : name);
        v.put("url", peers.portal() + link);
        return peers.sendAll(List.of(new Message(userId, email, template, v, link, peers.look())));
    }

    /** The university's first ODeL admin (when a course has no exam officer on Staffing). */
    public UUID firstAdmin() {
        try {
            StaffView s = internal.get(InternalClient.Service.IDENTITY, "/internal/first-admin", StaffView.class);
            return s == null ? null : s.id();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
