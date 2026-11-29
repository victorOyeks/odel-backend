package com.odel.results.service;

import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.*;
import org.springframework.stereotype.Service;

import java.util.*;

/** Messages through notification-service: staff by email and bell, students by email, bell and push (never SMS). Failures are logged, never fatal. */
@Service
public class Notifier {
    private final PeerClient peers;

    public Notifier(PeerClient peers) {
        this.peers = peers;
    }

    public static String sheetLink(UUID sheetId) {
        return "/staff/results/sheets/" + sheetId;
    }

    public static final String APPROVALS_LINK = "/staff/results/approvals";
    public static final String CHANGES_LINK = "/staff/results/changes";

    public static String studentLink(UUID semesterId) {
        return semesterId == null ? "/results" : "/results/semesters/" + semesterId;
    }

    /** One message per staff member (a person is told once per call). */
    public void toStaff(Collection<UUID> userIds, String template, Map<String, ?> extra, String link) {
        List<Message> out = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(userIds)) {
            if (id == null) continue;
            String email = null, name = null;
            try {
                StaffView s = peers.user(id);
                email = s == null ? null : s.email();
                name = s == null ? null : s.fullName();
            } catch (RuntimeException ignored) { }
            Map<String, Object> v = new LinkedHashMap<>();
            if (extra != null) v.putAll(extra);
            v.putIfAbsent("name", name == null ? "" : name);
            v.put("url", portal() + link);
            out.add(new Message(id, email, template, v, link, look()));
        }
        peers.sendAll(out);
    }

    public record ToStudent(StudentRef student, String template, Map<String, ?> vars, String link) {}

    public void toStudents(List<ToStudent> list) {
        if (list.isEmpty()) return;
        String portal = portal();
        TenantLook look = look();
        List<Message> out = new ArrayList<>();
        for (ToStudent t : list) {
            if (t.student() == null || t.student().userId() == null) continue;
            Map<String, Object> v = new LinkedHashMap<>(t.vars());
            v.putIfAbsent("firstName", t.student().firstName() == null ? t.student().fullName() : t.student().firstName());
            v.put("url", portal + t.link());
            out.add(new Message(t.student().userId(), t.student().email(), t.template(), v, t.link(), look));
        }
        peers.sendAll(out);
    }

    private String portal() {
        try {
            return peers.portal();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private TenantLook look() {
        try {
            return peers.look();
        } catch (RuntimeException e) {
            return new TenantLook("", "", "#1A2368");
        }
    }
}
