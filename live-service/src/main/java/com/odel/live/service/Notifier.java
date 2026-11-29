package com.odel.live.service;

import com.odel.live.client.PeerClient;
import com.odel.live.dto.PeerDtos.*;
import com.odel.live.entity.LiveClass;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Messages through notification-service (email, bell, push; never SMS or WhatsApp): to the students registered for a class's course
 * that semester, and to the lecturer. Links open the web app: students /live-classes/{id}, staff /staff/live-classes/{id}.
 */
@Service
public class Notifier {
    private static final Logger log = LoggerFactory.getLogger(Notifier.class);
    private final PeerClient peers;
    private final Directory directory;

    public Notifier(PeerClient peers, Directory directory) {
        this.peers = peers;
        this.directory = directory;
    }

    public static String studentLink(UUID classId) {
        return "/live-classes/" + classId;
    }

    public static String staffLink(UUID classId) {
        return "/staff/live-classes/" + classId;
    }

    /** The class's own words for every template: course, title, when, lecturer, note. */
    public Map<String, Object> vars(LiveClass c, String lecturer) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", c.getCourseCode());
        v.put("courseTitle", c.getCourseTitle());
        v.put("title", c.getTitle());
        v.put("when", Labels.when(c.getStartsAt(), c.getEndsAt()));
        v.put("day", Labels.day(Labels.date(c.getStartsAt())));
        v.put("time", Labels.time(c.getStartsAt()));
        v.put("lecturer", lecturer == null ? "Your lecturer" : lecturer);
        v.put("note", c.getNote() == null ? "" : c.getNote());
        return v;
    }

    /** One message per registered student of the class's course; returns how many were queued. */
    public int toStudents(LiveClass c, String template, Map<String, Object> extra) {
        List<CourseStudent> list;
        try {
            list = directory.classList(c.getCourseId(), c.getSemesterId());
        } catch (RuntimeException e) {
            log.warn("class list for {} not read: {}", c.getCourseCode(), e.getMessage());
            return 0;
        }
        if (list.isEmpty()) return 0;
        Map<UUID, StudentRef> roster;
        try {
            roster = peers.roster().stream().collect(Collectors.toMap(StudentRef::id, Function.identity(), (x, y) -> x));
        } catch (RuntimeException e) {
            roster = Map.of();
        }
        String link = studentLink(c.getId());
        String url = peers.portal() + link;
        TenantLook look = peers.look();
        Map<String, Object> base = new LinkedHashMap<>(vars(c, peers.name(c.getHostUserId())));
        if (extra != null) base.putAll(extra);
        base.put("classUrl", url);
        List<Message> messages = new ArrayList<>();
        for (CourseStudent s : list) {
            if (s.userId() == null) continue;
            StudentRef r = roster.get(s.studentId());
            Map<String, Object> v = new LinkedHashMap<>(base);
            v.put("firstName", r != null && r.firstName() != null ? r.firstName() : firstWord(s.fullName()));
            v.put("joinAs", joinAs(s.fullName(), s.matricNumber()));
            messages.add(new Message(s.userId(), r == null ? null : r.email(), template, v, link, look));
        }
        return peers.sendAll(messages) ? messages.size() : 0;
    }

    public void toLecturer(UUID userId, String template, Map<String, ?> extra, String link) {
        if (userId == null) return;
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
        peers.sendAll(List.of(new Message(userId, email, template, v, link, peers.look())));
    }

    static String firstWord(String name) {
        if (name == null || name.isBlank()) return "there";
        return name.trim().split("\\s+")[0];
    }

    /** "Adeola Okafor 24/0153": the name students join Meet with. */
    public static String joinAs(String fullName, String matric) {
        return (fullName == null ? "" : fullName.trim()) + " " + NameMatcher.key(matric);
    }
}
