package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.CentreMessage;
import com.odel.centre.entity.MessageRecipient;
import com.odel.centre.repository.MessageRecipientRepository;
import com.odel.centre.repository.MessageRepository;
import com.odel.centre.service.StudentRows.Query;
import com.odel.centre.service.StudentRows.Row;
import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Messages by email and the in-app bell (no SMS): the coordinator, ODeL admin or director to students of a centre (CD-08 many, CD-08b
 * one, "Message these 37" by filter), and the director to staff (DR-05 lecturer, DR-05b coordinator, DR-05c HOD with the lecturer
 * copied). Recipients are always worked out here; each one's delivery is read from notification-service when the message is opened.
 */
@Service
public class MessageService {
    static final int MAX_RECIPIENTS = 5000;

    private final MessageRepository messages;
    private final MessageRecipientRepository recipients;
    private final CentreStudents students;
    private final Directory directory;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final Clock clock;

    public MessageService(MessageRepository messages, MessageRecipientRepository recipients, CentreStudents students, Directory directory,
                          PeerClient peers, Notifier notifier, AuditService audit, Clock clock) {
        this.messages = messages;
        this.recipients = recipients;
        this.students = students;
        this.directory = directory;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
    }

    record Person(MessageRecipient.Kind kind, UUID personId, UUID userId, String name, String firstName, String matric, String role, boolean copy, String email) {}

    // ------------------------------------------------------------------ to students (CD-08, CD-08b)

    @Transactional
    public Map<String, Object> toStudents(CentreRef centre, StudentMessageIn in, AuditService.Actor actor, Role role) {
        text(in == null ? null : in.subject(), in == null ? null : in.body());
        Recipients to = in.to();
        if (to == null || ((to.studentIds() == null || to.studentIds().isEmpty()) && to.filter() == null))
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose who gets the message.", Map.of("to", "Tick students, or send to a filtered list."));
        List<Row> rows;
        String audience;
        if (to.studentIds() != null && !to.studentIds().isEmpty()) {
            Set<UUID> want = new LinkedHashSet<>(to.studentIds());
            Map<UUID, Row> here = new HashMap<>();
            for (Row r : students.load(centre.id(), null).rows()) here.put(r.studentId(), r);
            rows = new ArrayList<>();
            for (UUID id : want) {
                Row r = here.get(id);
                if (r == null) {
                    StudentRef s = peers.roster().stream().filter(x -> x.id().equals(id)).findFirst()
                            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find one of the students. Refresh the list."));
                    throw CentreStudents.notHere(s, centre.name());
                }
                rows.add(r);
            }
            audience = rows.size() == 1 ? rows.get(0).fullName() + " · " + rows.get(0).matricNumber() : rows.size() + " students";
        } else {
            Filter f = to.filter();
            Query q = new Query(f.q(), f.programmeId(), f.level(), f.registration(), f.fee(), f.activity(), null, null);
            rows = StudentRows.filter(students.load(centre.id(), null).rows(), q);
            audience = rows.size() + " students" + describe(f);
        }
        if (rows.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_recipient", "Nobody matches. Clear a filter or tick some students.");
        if (rows.size() > MAX_RECIPIENTS) throw new ApiException(HttpStatus.BAD_REQUEST, "too_many", "A message can go to at most 5,000 students. Narrow the list.");
        List<Person> people = rows.stream().map(r -> new Person(MessageRecipient.Kind.STUDENT, r.studentId(), r.userId(), r.fullName(),
                r.firstName(), r.matricNumber(), "Student", false, r.email())).toList();
        return send(centre, in.subject(), in.body(), audience, people, actor, role, "/");
    }

    static String describe(Filter f) {
        List<String> parts = new ArrayList<>();
        if ("INACTIVE".equalsIgnoreCase(f.activity())) parts.add("inactive 14+ days");
        if ("ACTIVE".equalsIgnoreCase(f.activity())) parts.add("active");
        if ("NOT_PAID".equalsIgnoreCase(f.fee())) parts.add("fee not paid");
        if ("PAID".equalsIgnoreCase(f.fee())) parts.add("fee paid");
        if ("NOT_REGISTERED".equalsIgnoreCase(f.registration())) parts.add("not registered");
        if ("REGISTERED".equalsIgnoreCase(f.registration())) parts.add("registered");
        if (f.level() != null) parts.add(f.level() + " level");
        if (f.q() != null && !f.q().isBlank()) parts.add("matching \"" + f.q().trim() + "\"");
        return parts.isEmpty() ? "" : " · " + String.join(", ", parts);
    }

    // ------------------------------------------------------------------ to staff (DR-05, DR-05b, DR-05c)

    @Transactional
    public Map<String, Object> toStaff(StaffMessageIn in, AuditService.Actor actor, Role role) {
        text(in == null ? null : in.subject(), in == null ? null : in.body());
        String kind = in.to() == null ? "" : in.to().trim().toUpperCase(Locale.ROOT);
        List<Person> people = new ArrayList<>();
        String audience;
        CentreRef centre = null;
        switch (kind) {
            case "LECTURER", "HOD" -> {
                if (in.courseId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the course.", Map.of("courseId", "Name the course."));
                SemesterItem sem = directory.pick(null);
                if (sem == null) throw new ApiException(HttpStatus.CONFLICT, "no_session", "No academic session is set up yet.");
                TaughtCourse tc = Optional.ofNullable(peers.teaching(sem.sessionId())).map(Teaching::items).orElse(List.of()).stream()
                        .filter(t -> t.course() != null && in.courseId().equals(t.course().id())).findFirst().orElse(null);
                CourseInfo ci = peers.course(in.courseId()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that course."));
                UUID lecturer = tc == null ? null : tc.lecturerId();
                UUID hod = hodOf(sem.sessionId(), in.courseId());
                if (kind.equals("LECTURER")) {
                    if (lecturer == null) throw new ApiException(HttpStatus.CONFLICT, "no_recipient", ci.code() + " has no lecturer this session. Ask the ODeL office to name one on Staffing.");
                    people.add(staff(lecturer, "Lecturer", false));
                    if (Boolean.TRUE.equals(in.copyHod()) && hod != null && !hod.equals(lecturer)) people.add(staff(hod, "HOD", true));
                    audience = people.get(0).name() + " (lecturer, " + ci.code() + ")" + (people.size() > 1 ? " · copy: " + people.get(1).name() + " (HOD)" : "");
                } else {
                    if (hod == null) throw new ApiException(HttpStatus.CONFLICT, "no_recipient", ci.code() + "'s department has no HOD on the platform yet. Ask the ODeL office.");
                    people.add(staff(hod, "HOD", false));
                    if (lecturer != null && !lecturer.equals(hod)) people.add(staff(lecturer, "Lecturer", true));
                    audience = people.get(0).name() + " (HOD, " + ci.code() + ")" + (people.size() > 1 ? " · copy: " + people.get(1).name() + " (lecturer)" : "");
                }
            }
            case "COORDINATOR" -> {
                if (in.centreId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the centre.", Map.of("centreId", "Name the centre."));
                centre = directory.centres().stream().filter(c -> c.id().equals(in.centreId())).findFirst()
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre."));
                final String cname = centre.name();
                UUID co = directory.coordinatorOf(centre.id()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "no_recipient",
                        cname + " has no coordinator this session. Ask the ODeL office to name one on Staffing."));
                people.add(staff(co, "Coordinator", false));
                audience = people.get(0).name() + " (coordinator, " + centre.name() + ")";
            }
            default -> throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose who gets the message.", Map.of("to", "Use LECTURER, HOD or COORDINATOR."));
        }
        return send(centre, in.subject(), in.body(), audience, people, actor, role, "/staff");
    }

    private UUID hodOf(UUID sessionId, UUID courseId) {
        Structure st;
        try {
            st = peers.structure(sessionId);
        } catch (RuntimeException e) {
            return null;
        }
        if (st == null || st.courses() == null) return null;
        UUID dept = st.courses().stream().filter(c -> courseId.equals(c.id())).map(CourseHome::departmentId).filter(Objects::nonNull).findFirst().orElse(null);
        if (dept == null) return null;
        for (StaffMember m : peers.staff(Role.HOD.name())) {
            if (m.roles() == null || "SUSPENDED".equalsIgnoreCase(m.status())) continue;
            for (StaffRole r : m.roles()) if ("HOD".equals(r.role()) && dept.equals(r.scopeId())) return m.id();
        }
        return null;
    }

    private Person staff(UUID userId, String role, boolean copy) {
        StaffView v;
        try {
            v = peers.user(userId);
        } catch (RuntimeException e) {
            v = null;
        }
        String name = v == null || v.fullName() == null ? "Staff member" : v.fullName();
        return new Person(MessageRecipient.Kind.STAFF, userId, userId, name, name, null, role, copy, v == null ? null : v.email());
    }

    private static void text(String subject, String body) {
        Map<String, String> f = new LinkedHashMap<>();
        if (subject == null || subject.isBlank() || subject.trim().length() > 150) f.put("subject", "Write a subject of up to 150 characters.");
        if (body == null || body.isBlank() || body.trim().length() > 5000) f.put("body", "Write the message (up to 5,000 characters).");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the message.", f);
    }

    private Map<String, Object> send(CentreRef centre, String subject, String body, String audience, List<Person> people, AuditService.Actor actor,
                                     Role role, String link) {
        Instant now = clock.instant();
        CentreMessage m = new CentreMessage();
        m.setId(UUID.randomUUID());
        m.setCentreId(centre == null ? null : centre.id());
        m.setCentreName(centre == null ? null : centre.name());
        m.setSubject(subject.trim());
        m.setBody(body.trim());
        m.setSenderId(actor.userId());
        m.setSenderName(actor.name());
        m.setSenderRole(role == null ? null : role.name());
        m.setAudience(audience.length() > 300 ? audience.substring(0, 300) : audience);
        m.setRecipientCount(people.size());
        m.setCreatedAt(now);
        messages.saveAndFlush(m);
        Map<String, Object> vars = new HashMap<>();
        vars.put("subject", m.getSubject());
        vars.put("body", m.getBody());
        vars.put("sender", actor.name());
        vars.put("senderRole", role == null ? "" : role.label());
        vars.put("centre", centre == null ? "the ODeL office" : centre.name());
        List<Notifier.To> to = people.stream().map(p -> new Notifier.To(p.userId(), p.email(), p.firstName() == null ? p.name() : p.firstName())).toList();
        List<UUID> emailIds = notifier.send(to, "centre.message", vars, link);
        List<MessageRecipient> rows = new ArrayList<>(people.size());
        for (int i = 0; i < people.size(); i++) {
            Person p = people.get(i);
            MessageRecipient r = new MessageRecipient();
            r.setId(UUID.randomUUID());
            r.setMessageId(m.getId());
            r.setKind(p.kind());
            r.setPersonId(p.personId());
            r.setUserId(p.userId());
            r.setName(p.name());
            r.setMatricNumber(p.matric());
            r.setRoleLabel(p.role());
            r.setCopy(p.copy());
            r.setEmail(p.email());
            r.setEmailMessageId(i < emailIds.size() ? emailIds.get(i) : null);
            rows.add(r);
        }
        recipients.saveAll(rows);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_MESSAGE_SENT", "CENTRE_MESSAGE", m.getId(),
                "\"" + m.getSubject() + "\" to " + m.getAudience() + (centre == null ? "" : " (" + centre.name() + ")"), null, Map.of("count", people.size())));
        Map<String, Object> out = view(m, rows, false);
        out.put("message", sentMessage(people));
        return out;
    }

    /** "Message sent to 3 students"; for staff the names, the copy last ("Message sent to Dr Funmi Bello · copy to Prof. Kehinde Adeyemi"). */
    static String sentMessage(List<Person> people) {
        if (people.size() == 1) {
            return "Message sent to " + people.get(0).name();
        }
        if (people.get(0).kind() == MessageRecipient.Kind.STUDENT) {
            return "Message sent to " + people.size() + " students";
        }
        List<String> to = new ArrayList<>();
        List<String> copies = new ArrayList<>();
        for (Person person : people) {
            if (person.copy()) {
                copies.add(person.name());
            } else {
                to.add(person.name());
            }
        }
        String text = "Message sent to " + String.join(", ", to);
        if (!copies.isEmpty()) {
            text = text + " · copy to " + String.join(", ", copies);
        }
        return text;
    }

    // ------------------------------------------------------------------ reading

    public CentreMessage get(UUID id) {
        return messages.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that message."));
    }

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> list(Optional<Set<UUID>> centres, UUID centreId, int page, int size) {
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<CentreMessage> p;
        if (centreId != null) p = messages.forCentres(List.of(centreId), pr);
        else if (centres.isPresent()) p = centres.get().isEmpty() ? Page.empty(pr) : messages.forCentres(centres.get(), pr);
        else p = messages.all(pr);
        return PageResponse.of(p, x -> view(x, List.of(), false));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(CentreMessage m) {
        List<MessageRecipient> rs = recipients.forMessage(m.getId());
        return view(m, rs, true);
    }

    Map<String, Object> view(CentreMessage m, List<MessageRecipient> rs, boolean withRecipients) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.getId());
        if (m.getCentreId() != null) out.put("centre", Map.of("id", m.getCentreId(), "name", m.getCentreName()));
        out.put("subject", m.getSubject());
        out.put("body", m.getBody());
        Map<String, Object> from = new LinkedHashMap<>();
        from.put("name", m.getSenderName());
        if (m.getSenderRole() != null) {
            try {
                from.put("role", Role.valueOf(m.getSenderRole()).label());
            } catch (IllegalArgumentException e) {
                from.put("role", m.getSenderRole());
            }
        }
        out.put("from", from);
        out.put("audience", m.getAudience());
        out.put("sentAt", m.getCreatedAt());
        out.put("sentLabel", Labels.at(m.getCreatedAt()));
        out.put("count", m.getRecipientCount());
        if (!rs.isEmpty()) {
            Map<UUID, DeliveryStatus> st = peers.delivery(rs.stream().map(MessageRecipient::getEmailMessageId).filter(Objects::nonNull).toList());
            int sent = 0, queued = 0, failed = 0, none = 0;
            List<Map<String, Object>> list = new ArrayList<>();
            for (MessageRecipient r : rs) {
                String status;
                String error = null;
                if (r.getEmailMessageId() == null) status = r.getEmail() == null ? "NO_EMAIL" : "QUEUED";
                else {
                    DeliveryStatus d = st.get(r.getEmailMessageId());
                    status = d == null ? "QUEUED" : switch (d.status()) {
                        case "SENT", "DELIVERED" -> "SENT";
                        case "FAILED", "BOUNCED" -> "FAILED";
                        case "SKIPPED" -> "SKIPPED";
                        default -> "QUEUED";
                    };
                    if (d != null) error = d.error();
                }
                switch (status) {
                    case "SENT" -> sent++;
                    case "FAILED" -> failed++;
                    case "NO_EMAIL", "SKIPPED" -> none++;
                    default -> queued++;
                }
                if (withRecipients) {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("name", r.getName());
                    x.put("matricNumber", r.getMatricNumber());
                    x.put("role", r.getRoleLabel());
                    x.put("copy", r.isCopy());
                    x.put("email", mask(r.getEmail()));
                    x.put("status", status);
                    x.put("error", error);
                    x.put("bell", r.getUserId() != null);
                    list.add(x);
                }
            }
            out.put("delivery", Map.of("sent", sent, "queued", queued, "failed", failed, "notSent", none));
            if (withRecipients) out.put("recipients", list);
        }
        return out;
    }

    static String mask(String email) {
        if (email == null) return null;
        int at = email.indexOf('@');
        if (at <= 1) return email;
        return email.charAt(0) + "•••" + email.substring(at);
    }
}
