package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.security.Role;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.GroupDtos.*;
import com.odel.support.dto.PeerDtos.*;
import com.odel.support.entity.GroupMessage;
import com.odel.support.repository.GroupMessageRepository;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * The facilitator's groups (US-13): a course at a centre, from academic staffing (one facilitator per course per centre). Its students
 * are those registered for the course this semester at that centre (registration-service); who is inactive comes from
 * reporting-service (the same 14-day rule the coordinator sees). Messages go through centre-service, so they are kept and delivered
 * exactly like a coordinator's. Nothing is duplicated here.
 */
@Service
public class GroupService {
    static final int MAX_RECIPIENTS = 5000;

    private final PeerClient peers;
    private final SemesterLookup semesters;
    private final GroupMessageRepository sent;
    private final Clock clock;

    public GroupService(PeerClient peers, SemesterLookup semesters, GroupMessageRepository sent, Clock clock) {
        this.peers = peers;
        this.semesters = semesters;
        this.sent = sent;
        this.clock = clock;
    }

    /** One group: the course, the centre, and the semester its class list is read for. */
    record Group(CourseRef course, UUID centreId, String centreName, SemesterItem semester) {}

    /** The group's students joined with their activity (activity null when reporting-service could not be read). */
    record Roll(List<CourseStudent> students, Map<UUID, ActivityItem> activity, boolean activityAvailable, Instant computedAt) {}

    // ------------------------------------------------------------------ reading

    /**
     * The caller's groups with student and inactive counts (FG-01). A facilitator has a handful of groups; each distinct course's class
     * list and each centre's activity is read once (and cached), never once per student.
     */
    public Groups myGroups(Caller caller) {
        requireReader(caller);
        List<Group> groups = groupsOf(caller);
        List<GroupView> items = new ArrayList<>();
        Instant computedAt = null;
        for (Group group : groups) {
            Roll roll = roll(group);
            Integer inactive = null;
            if (roll.activityAvailable()) {
                inactive = countInactive(roll);
                computedAt = roll.computedAt();
            }
            items.add(new GroupView(
                    new CourseView(group.course().id(), group.course().code(), group.course().title()),
                    new CentreView(group.centreId(), group.centreName()),
                    roll.students().size(),
                    inactive,
                    roll.activityAvailable()));
        }
        return new Groups(items, computedAt);
    }

    /** The group's students (FG-01b all, FG-02 inactive, FG-02b nobody inactive), searched by name or matric number. */
    public Members members(Caller caller, UUID courseId, UUID centreId, String activity, String q, int page, int size) {
        requireReader(caller);
        Group group = group(caller, courseId, centreId);
        Roll roll = roll(group);
        String search = TicketService.trimmed(q).toLowerCase(Locale.ROOT);
        boolean onlyInactive = "INACTIVE".equalsIgnoreCase(activity);
        boolean onlyActive = "ACTIVE".equalsIgnoreCase(activity);
        Instant now = clock.instant();
        List<Member> matching = new ArrayList<>();
        for (CourseStudent student : roll.students()) {
            ActivityItem seen = roll.activity().get(student.studentId());
            boolean inactive = seen != null && seen.inactive();
            if (onlyInactive && !inactive) {
                continue;
            }
            if (onlyActive && (seen == null || inactive)) {
                continue;
            }
            if (!search.isEmpty() && !matches(student, search)) {
                continue;
            }
            matching.add(member(student, seen, roll.activityAvailable(), now));
        }
        matching.sort(Comparator.comparing(Member::fullName));
        int pageNumber = Math.max(0, page);
        int pageSize = Math.min(100, Math.max(1, size));
        int from = Math.min(matching.size(), pageNumber * pageSize);
        int to = Math.min(matching.size(), from + pageSize);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("all", roll.students().size());
        counts.put("inactive", countInactive(roll));
        String emptyMessage = null;
        if (onlyInactive && counts.get("inactive") == 0 && roll.activityAvailable()) {
            emptyMessage = "Nobody in " + group.course().code() + " · " + group.centreName() + " has been inactive for 14 days.";
        }
        if (onlyInactive && !roll.activityAvailable()) {
            emptyMessage = "Activity is being worked out. Try again soon.";
        }
        return new Members(matching.subList(from, to), pageNumber, pageSize, matching.size(), counts, roll.activityAvailable(),
                roll.computedAt(), emptyMessage);
    }

    // ------------------------------------------------------------------ messages (FG-03)

    /** Messages the group's inactive students, all of them, or the ticked ones, in one click, through centre-service. */
    public Map<String, Object> message(Caller caller, UUID courseId, UUID centreId, MessageIn in) {
        requireReader(caller);
        if (caller.readsOnly()) {
            throw Callers.readOnly();
        }
        checkText(in);
        Group group = group(caller, courseId, centreId);
        Roll roll = roll(group);
        List<UUID> recipients = recipients(group, roll, in);
        if (recipients.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "no_recipient", "Nobody to message: nobody in the group matches. Choose all students or tick some.");
        }
        if (recipients.size() > MAX_RECIPIENTS) {
            throw ApiException.badRequest("too_many", "A message can go to at most 5,000 students.");
        }
        Sender sender = new Sender(caller.userId(), caller.name(), caller.role().name());
        Map<String, Object> result = peers.sendGroupMessage(centreId, new GroupMessageIn(recipients, in.subject().trim(), in.body().trim(), sender));
        GroupMessage row = keep(caller, group, in.subject().trim(), result, recipients.size());
        Map<String, Object> out = new LinkedHashMap<>(result);
        out.put("groupMessageId", row.getId());
        return out;
    }

    /** The messages sent to groups (FG-04): a facilitator's own, or everyone's for the ODeL office, director and management. */
    public PageResponse<SentRow> sentMessages(Caller caller, int page, int size) {
        requireReader(caller);
        UUID senderId = null;
        if (caller.is(Role.FACILITATOR)) {
            senderId = caller.userId();
        }
        Page<GroupMessage> found = sent.sentBy(senderId, TicketQueries.pageRequest(page, size));
        List<SentRow> items = new ArrayList<>();
        for (GroupMessage message : found.getContent()) {
            items.add(new SentRow(
                    message.getId(),
                    new CourseView(message.getCourseId(), message.getCourseCode(), null),
                    new CentreView(message.getCentreId(), message.getCentreName()),
                    message.getSubject(),
                    message.getAudience(),
                    message.getRecipientCount(),
                    message.getSenderName(),
                    message.getSentAt(),
                    Labels.at(message.getSentAt())));
        }
        return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** One sent message with each student's delivery (FG-03b), from centre-service. */
    public Map<String, Object> sentMessage(Caller caller, UUID id) {
        requireReader(caller);
        GroupMessage message = sent.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that message."));
        if (caller.is(Role.FACILITATOR) && !caller.userId().equals(message.getSenderId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that message.");
        }
        return peers.centreMessage(message.getCentreMessageId());
    }

    // ------------------------------------------------------------------ steps

    private static void requireReader(Caller caller) {
        Role role = caller.role();
        if (role != Role.FACILITATOR && role != Role.ODEL_ADMIN && !caller.readsOnly()) {
            throw ApiException.forbidden();
        }
    }

    /** The groups this session: a facilitator's own; for the ODeL office, director and management every group. */
    List<Group> groupsOf(Caller caller) {
        SemesterItem current = semesters.current();
        Teaching teaching = peers.teaching(current.sessionId());
        Map<UUID, String> centreNames = centreNames();
        List<Group> groups = new ArrayList<>();
        if (teaching == null || teaching.items() == null) {
            return groups;
        }
        for (TaughtCourse taught : teaching.items()) {
            if (taught.facilitators() == null) {
                continue;
            }
            for (Facilitator facilitator : taught.facilitators()) {
                boolean mine = caller.userId().equals(facilitator.userId());
                if (caller.is(Role.FACILITATOR) && !mine) {
                    continue;
                }
                if (facilitator.centreId() == null) {
                    continue;
                }
                SemesterItem semester = semesters.forCourse(taught.course().semester());
                String centreName = centreNames.getOrDefault(facilitator.centreId(), "Study centre");
                groups.add(new Group(taught.course(), facilitator.centreId(), centreName, semester));
            }
        }
        groups.sort(Comparator.comparing((Group group) -> group.course().code()).thenComparing(Group::centreName));
        return groups;
    }

    /** One of the caller's groups, else 403 not_your_group. */
    private Group group(Caller caller, UUID courseId, UUID centreId) {
        for (Group group : groupsOf(caller)) {
            if (group.course().id().equals(courseId) && group.centreId().equals(centreId)) {
                return group;
            }
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "not_your_group", "This is not one of your groups. Your groups are on My groups.");
    }

    private Map<UUID, String> centreNames() {
        Map<UUID, String> names = new HashMap<>();
        for (CentreCoordinator centre : peers.coordinators()) {
            names.put(centre.centreId(), centre.centreName());
        }
        return names;
    }

    /** The group's students (class list at that centre) and their activity: one call each, both cached. */
    private Roll roll(Group group) {
        List<CourseStudent> students = new ArrayList<>();
        for (CourseStudent student : peers.classList(group.course().id(), group.semester().id())) {
            if (group.centreId().equals(student.centreId())) {
                students.add(student);
            }
        }
        Optional<Activity> activity = peers.activity(group.centreId());
        Map<UUID, ActivityItem> byStudent = new HashMap<>();
        if (activity.isEmpty() || activity.get().items() == null) {
            return new Roll(students, byStudent, false, null);
        }
        for (ActivityItem item : activity.get().items()) {
            byStudent.put(item.studentId(), item);
        }
        return new Roll(students, byStudent, true, activity.get().computedAt());
    }

    private static int countInactive(Roll roll) {
        int inactive = 0;
        for (CourseStudent student : roll.students()) {
            ActivityItem seen = roll.activity().get(student.studentId());
            if (seen != null && seen.inactive()) {
                inactive++;
            }
        }
        return inactive;
    }

    /** INACTIVE: the group's inactive students; ALL: everyone; SELECTED: the ticked ones, each of whom must be in the group. */
    static List<UUID> recipients(Group group, Roll roll, MessageIn in) {
        String to = TicketService.trimmed(in.to()).toUpperCase(Locale.ROOT);
        List<UUID> ids = new ArrayList<>();
        if (to.equals("SELECTED")) {
            Set<UUID> inGroup = new HashSet<>();
            for (CourseStudent student : roll.students()) {
                inGroup.add(student.studentId());
            }
            List<UUID> ticked = in.studentIds() == null ? List.of() : in.studentIds();
            for (UUID id : ticked) {
                if (!inGroup.contains(id)) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "not_your_group", "One of the students is not in " + group.course().code()
                            + " · " + group.centreName() + ". Refresh the list.");
                }
                if (!ids.contains(id)) {
                    ids.add(id);
                }
            }
            return ids;
        }
        if (to.equals("INACTIVE") && !roll.activityAvailable()) {
            throw new ApiException(HttpStatus.CONFLICT, "activity_unavailable", "Activity is being worked out. Try again soon, or message all students.");
        }
        if (!to.equals("INACTIVE") && !to.equals("ALL")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose who gets the message.", Map.of("to", "Use INACTIVE, ALL or SELECTED."));
        }
        for (CourseStudent student : roll.students()) {
            ActivityItem seen = roll.activity().get(student.studentId());
            boolean inactive = seen != null && seen.inactive();
            if (to.equals("ALL") || inactive) {
                ids.add(student.studentId());
            }
        }
        return ids;
    }

    private static void checkText(MessageIn in) {
        Map<String, String> fields = new LinkedHashMap<>();
        String subject = TicketService.trimmed(in.subject());
        String body = TicketService.trimmed(in.body());
        if (subject.isEmpty() || subject.length() > 150) {
            fields.put("subject", "Write a subject of up to 150 characters.");
        }
        if (body.isEmpty() || body.length() > 5000) {
            fields.put("body", "Write the message (up to 5,000 characters).");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the message.", fields);
        }
    }

    private GroupMessage keep(Caller caller, Group group, String subject, Map<String, Object> result, int count) {
        GroupMessage row = new GroupMessage();
        row.setId(UUID.randomUUID());
        row.setCentreMessageId(UUID.fromString(String.valueOf(result.get("id"))));
        row.setCourseId(group.course().id());
        row.setCourseCode(group.course().code());
        row.setCentreId(group.centreId());
        row.setCentreName(group.centreName());
        row.setSubject(subject);
        row.setAudience(audience(group, result, count));
        row.setRecipientCount(count);
        row.setSenderId(caller.userId());
        row.setSenderName(caller.name());
        row.setSentAt(clock.instant());
        return sent.save(row);
    }

    private static String audience(Group group, Map<String, Object> result, int count) {
        String audience = group.course().code() + " · " + group.centreName() + " · " + count + " students";
        if (result.get("audience") != null) {
            audience = String.valueOf(result.get("audience"));
        }
        if (audience.length() > 300) {
            return audience.substring(0, 300);
        }
        return audience;
    }

    private static boolean matches(CourseStudent student, String search) {
        String name = student.fullName() == null ? "" : student.fullName().toLowerCase(Locale.ROOT);
        String matric = student.matricNumber() == null ? "" : student.matricNumber().toLowerCase(Locale.ROOT);
        return name.contains(search) || matric.contains(search);
    }

    private static Member member(CourseStudent student, ActivityItem seen, boolean available, Instant now) {
        if (!available) {
            return new Member(student.studentId(), student.matricNumber(), student.fullName(), null, null, null, null);
        }
        if (seen == null) {
            return new Member(student.studentId(), student.matricNumber(), student.fullName(), null, "Never", false, null);
        }
        return new Member(
                student.studentId(),
                student.matricNumber(),
                student.fullName(),
                seen.lastActiveAt(),
                Labels.lastActive(seen.lastActiveAt(), now),
                seen.inactive(),
                seen.daysInactive());
    }
}
