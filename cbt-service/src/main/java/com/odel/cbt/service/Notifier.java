package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.Candidate;
import com.odel.cbt.entity.ExamSlot;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Messages through notification-service (email, bell, push; never SMS). Students' links open the exam timetable (/exams), staff links
 * the console or the timetable (/staff/exams/...).
 */
@Service
public class Notifier {
    public static final String STUDENT_LINK = "/exams";
    private final PeerClient peers;

    public Notifier(PeerClient peers) {
        this.peers = peers;
    }

    public Map<String, Object> slotVars(ExamSlot s) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", s.getCourseCode());
        v.put("courseTitle", s.getCourseTitle());
        v.put("when", Labels.when(s.getStartsAt(), s.getEndsAt()));
        v.put("day", Labels.day(Labels.date(s.getStartsAt())));
        v.put("time", Labels.time(s.getStartsAt()));
        v.put("mode", s.cbt() ? "CBT (computer-based test)" : "Paper");
        v.put("duration", s.getDurationMinutes() + " minutes");
        return v;
    }

    /** The same template to each candidate, with her own words added by {@code each}; returns how many were queued. */
    public int toCandidates(List<Candidate> cs, String template, Map<String, Object> base, java.util.function.Function<Candidate, Map<String, Object>> each,
                            java.util.function.Function<Candidate, List<Attachment>> files) {
        if (cs.isEmpty()) return 0;
        String url = peers.portal() + STUDENT_LINK;
        TenantLook look = peers.look();
        List<Message> out = new ArrayList<>();
        for (Candidate c : cs) {
            if (c.getUserId() == null && c.getEmail() == null) continue;
            Map<String, Object> v = new LinkedHashMap<>(base);
            v.put("firstName", c.getFirstName() == null ? firstWord(c.getFullName()) : c.getFirstName());
            v.put("centre", c.getCentreName());
            v.put("examsUrl", url);
            if (each != null) v.putAll(each.apply(c));
            out.add(new Message(c.getUserId(), c.getEmail(), template, v, STUDENT_LINK, look, files == null ? null : files.apply(c)));
        }
        return peers.sendAll(out) ? out.size() : 0;
    }

    public void toStaff(Collection<UUID> userIds, String template, Map<String, Object> vars, String link) {
        TenantLook look = peers.look();
        List<Message> out = new ArrayList<>();
        for (UUID u : new LinkedHashSet<>(userIds)) {
            if (u == null) continue;
            String email = null, name = null;
            try {
                StaffView s = peers.user(u);
                email = s == null ? null : s.email();
                name = s == null ? null : s.fullName();
            } catch (RuntimeException ignored) { }
            Map<String, Object> v = new LinkedHashMap<>(vars);
            v.putIfAbsent("name", name == null ? "" : name);
            v.put("url", peers.portal() + link);
            out.add(new Message(u, email, template, v, link, look, null));
        }
        peers.sendAll(out);
    }

    static String firstWord(String name) {
        if (name == null || name.isBlank()) return "there";
        return name.trim().split("\\s+")[0];
    }
}
