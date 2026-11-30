package com.odel.academic.service;

import com.odel.academic.client.IdentityClient;
import com.odel.academic.client.NotificationClient;
import com.odel.academic.client.NotificationClient.Message;
import com.odel.academic.client.StudentsClient;
import com.odel.academic.dto.CloseDtos.StudentRef;
import com.odel.academic.dto.PeerDtos.Staff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who is told about a semester close or a new session (B11), by email and the in-app bell, in one bulk send. Students: those with
 * an account who are active. Staff: everyone on the staff list who is not suspended.
 */
@Component
public class CloseNotifier {
    private static final Logger log = LoggerFactory.getLogger(CloseNotifier.class);
    private final StudentsClient students;
    private final IdentityClient identity;
    private final NotificationClient notifications;

    public CloseNotifier(StudentsClient students, IdentityClient identity, NotificationClient notifications) {
        this.students = students;
        this.identity = identity;
        this.notifications = notifications;
    }

    /** The people to tell; an empty list when a service does not answer (telling never stops a close). */
    public record People(List<StudentRef> students, List<Staff> staff) {}

    public People people() {
        List<StudentRef> studentList = List.of();
        List<Staff> staffList = List.of();
        try {
            studentList = activeStudents(students.roster());
        } catch (RuntimeException e) {
            log.warn("Student roster unavailable: {}", e.getMessage());
        }
        try {
            staffList = activeStaff(identity.staff(null));
        } catch (RuntimeException e) {
            log.warn("Staff list unavailable: {}", e.getMessage());
        }
        return new People(studentList, staffList);
    }

    static List<StudentRef> activeStudents(List<StudentRef> roster) {
        List<StudentRef> out = new ArrayList<>();
        for (StudentRef student : roster) {
            if (student.userId() != null && "ACTIVE".equals(student.status())) {
                out.add(student);
            }
        }
        return out;
    }

    static List<Staff> activeStaff(List<Staff> staff) {
        List<Staff> out = new ArrayList<>();
        for (Staff person : staff) {
            if (!person.suspended()) {
                out.add(person);
            }
        }
        return out;
    }

    /** semester.closed to students and semester.closed_staff to staff. */
    public void semesterClosed(People people, String semesterLabel, String closedOn, String closedBy, String cancelledNote, String nextStep) {
        Map<String, Object> tenant = notifications.look();
        String portal = notifications.portal();
        List<Message> messages = new ArrayList<>();
        for (StudentRef student : people.students()) {
            Map<String, Object> vars = new HashMap<>();
            vars.put("name", student.firstName());
            vars.put("semesterLabel", semesterLabel);
            vars.put("closedOn", closedOn);
            vars.put("cancelledNote", cancelledNote);
            vars.put("nextStep", nextStep);
            vars.put("url", portal + "/home");
            messages.add(new Message(student.userId(), student.email(), "semester.closed", vars, "/home", tenant));
        }
        for (Staff person : people.staff()) {
            Map<String, Object> vars = new HashMap<>();
            vars.put("name", person.fullName());
            vars.put("semesterLabel", semesterLabel);
            vars.put("closedOn", closedOn);
            vars.put("closedBy", closedBy);
            vars.put("cancelledNote", cancelledNote);
            vars.put("url", portal + "/staff");
            messages.add(new Message(person.id(), person.email(), "semester.closed_staff", vars, "/staff", tenant));
        }
        notifications.sendAll(messages);
    }

    /** semester.opened: registration for the semester opens (with its dates and fee). */
    public void semesterOpened(People people, String semesterLabel, String opensOn, String closesOn, String fee) {
        Map<String, Object> tenant = notifications.look();
        String portal = notifications.portal();
        List<Message> messages = new ArrayList<>();
        for (StudentRef student : people.students()) {
            Map<String, Object> vars = new HashMap<>();
            vars.put("name", student.firstName());
            vars.put("semesterLabel", semesterLabel);
            vars.put("opensOn", opensOn);
            vars.put("closesOn", closesOn);
            vars.put("fee", fee);
            vars.put("url", portal + "/registration");
            messages.add(new Message(student.userId(), student.email(), "semester.opened", vars, "/registration", tenant));
        }
        notifications.sendAll(messages);
    }

    /** One student's message when a session starts: promoted or kept at her level (session.started), or graduated. */
    public record SessionNews(StudentRef student, String templateKey, Map<String, Object> vars) {}

    public void sessionStarted(List<SessionNews> news) {
        Map<String, Object> tenant = notifications.look();
        String portal = notifications.portal();
        List<Message> messages = new ArrayList<>();
        for (SessionNews item : news) {
            StudentRef student = item.student();
            if (student.userId() == null) {
                continue;
            }
            Map<String, Object> vars = new HashMap<>(item.vars());
            vars.put("name", student.firstName());
            vars.put("url", portal + "/home");
            messages.add(new Message(student.userId(), student.email(), item.templateKey(), vars, "/home", tenant));
        }
        notifications.sendAll(messages);
    }
}
