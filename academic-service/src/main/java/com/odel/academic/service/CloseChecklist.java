package com.odel.academic.service;

import com.odel.academic.dto.CloseDtos.*;

import java.time.LocalDate;
import java.util.*;

/**
 * The semester close checklist (B11), worked out from what the other services answered. Blocking items stop the close; warnings
 * only tell the director what the close will do. A service that did not answer makes its item blocking ("could not check"), except
 * for warnings, which stay warnings.
 */
public final class CloseChecklist {
    private CloseChecklist() {}

    public static final String DONE = "DONE";
    public static final String WARNING = "WARNING";
    public static final String BLOCKING = "BLOCKING";
    static final int LIST_LIMIT = 50;
    static final String TRY_AGAIN = " could not be checked just now. Try again in a minute.";

    /**
     * Everything the checklist needs; a null part means that service did not answer. orderProblem: why this semester cannot be
     * closed yet whatever else is done (the 1st semester is still open, or the session is not the active one); null when none.
     */
    public record Facts(
            UUID semesterId,
            String orderProblem,
            RegistrationClose registration,
            ResultsClose results,
            Exams exams,
            Unsynced unsynced,
            LiveUpcoming live,
            TutorialsUpcoming tutorials,
            LocalDate closeDay) {}

    /** The checklist in the order the web shows it; the order item appears only when it blocks. */
    public static List<CheckItem> items(Facts facts) {
        List<CheckItem> items = new ArrayList<>();
        if (facts.orderProblem() != null) {
            items.add(new CheckItem("order", BLOCKING, 1, "Semester order", facts.orderProblem(), "/staff/academic/sessions", List.of()));
        }
        items.add(results(facts));
        items.add(exams(facts));
        items.add(approvals(facts));
        items.add(incomplete(facts));
        items.add(unpaid(facts));
        items.add(upcoming(facts));
        return items;
    }

    public static List<CheckItem> blocking(List<CheckItem> items) {
        List<CheckItem> out = new ArrayList<>();
        for (CheckItem item : items) {
            if (BLOCKING.equals(item.state())) {
                out.add(item);
            }
        }
        return out;
    }

    public static int count(List<CheckItem> items, String state) {
        int count = 0;
        for (CheckItem item : items) {
            if (state.equals(item.state())) {
                count++;
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- results published for every course taken

    static CheckItem results(Facts facts) {
        String title = "Results published";
        String link = "/staff/results/publish?semesterId=" + facts.semesterId();
        if (facts.registration() == null || facts.results() == null) {
            return new CheckItem("results", BLOCKING, 0, title, "Results" + TRY_AGAIN, link, List.of());
        }
        Map<UUID, String> sheetStatus = new HashMap<>();
        for (ResultSheet sheet : facts.results().sheets()) {
            sheetStatus.put(sheet.courseId(), sheet.status());
        }
        List<RegisteredCourse> courses = facts.registration().courses();
        List<CheckEntry> notPublished = new ArrayList<>();
        for (RegisteredCourse course : courses) {
            String status = sheetStatus.get(course.courseId());
            if (!"PUBLISHED".equals(status)) {
                notPublished.add(new CheckEntry(course.courseId(), course.code() + " " + course.title(), sheetLabel(status)));
            }
        }
        if (notPublished.isEmpty()) {
            String message = "Results are published for all " + plural(courses.size(), "course", "courses") + ".";
            if (courses.isEmpty()) {
                message = "No courses were registered this semester.";
            }
            return new CheckItem("results", DONE, 0, title, message, link, List.of());
        }
        String message = notPublished.size() + " of " + plural(courses.size(), "course has", "courses have")
                + " results not yet published. Publish them before closing.";
        if (courses.size() == 1) {
            message = courses.get(0).code() + " has results not yet published. Publish them before closing.";
        }
        return new CheckItem("results", BLOCKING, notPublished.size(), title, message, link, limited(notPublished));
    }

    /** Where a course's result sheet is, in words. */
    static String sheetLabel(String status) {
        if (status == null) {
            return "No result sheet yet";
        }
        if (status.equals("DRAFT")) {
            return "With the lecturer";
        }
        if (status.equals("RETURNED")) {
            return "Returned to the lecturer";
        }
        if (status.equals("SUBMITTED")) {
            return "In the approval chain";
        }
        if (status.equals("APPROVED")) {
            return "Approved, not published";
        }
        return status;
    }

    // ---------------------------------------------------------------- exams finished, CBT halls synced

    static CheckItem exams(Facts facts) {
        String title = "Exams finished";
        String link = "/staff/exams";
        if (facts.exams() == null || facts.unsynced() == null) {
            return new CheckItem("exams", BLOCKING, 0, title, "Exams" + TRY_AGAIN, link, List.of());
        }
        List<Exam> semesterExams = facts.exams().items();
        Map<UUID, Integer> unsyncedByExam = new HashMap<>();
        for (UnsyncedExam unsynced : facts.unsynced().items()) {
            unsyncedByExam.put(unsynced.examId(), unsynced.attempts());
        }
        List<CheckEntry> problems = new ArrayList<>();
        for (Exam exam : semesterExams) {
            if (!"MARKED".equals(exam.status())) {
                problems.add(new CheckEntry(exam.id(), exam.courseCode(), examLabel(exam.status())));
            }
            Integer unsynced = unsyncedByExam.get(exam.id());
            if (unsynced != null && unsynced > 0) {
                String detail = plural(unsynced, "answer sheet", "answer sheets") + " not yet synced from a CBT hall";
                problems.add(new CheckEntry(exam.id(), exam.courseCode(), detail));
            }
        }
        if (problems.isEmpty()) {
            String message = "Every exam is marked and every CBT hall has synced.";
            if (semesterExams.isEmpty()) {
                message = "No exams were set this semester.";
            }
            return new CheckItem("exams", DONE, 0, title, message, link, List.of());
        }
        String message = plural(problems.size(), "exam needs", "exam problems need") + " finishing before the semester can close.";
        return new CheckItem("exams", BLOCKING, problems.size(), title, message, link, limited(problems));
    }

    static String examLabel(String status) {
        if (status.equals("DRAFT")) {
            return "Exam not published yet";
        }
        if (status.equals("PUBLISHED")) {
            return "Waiting for the exam or its scores";
        }
        if (status.equals("MARKING")) {
            return "Marking not complete";
        }
        return status;
    }

    // ---------------------------------------------------------------- pending approvals

    static CheckItem approvals(Facts facts) {
        String title = "Pending approvals";
        String link = "/staff/registration/approvals";
        if (facts.registration() == null || facts.results() == null) {
            return new CheckItem("approvals", BLOCKING, 0, title, "Approvals" + TRY_AGAIN, link, List.of());
        }
        int late = facts.registration().lateRequestsPending();
        int changes = facts.registration().changeRequestsPending();
        int resultChanges = facts.results().changeRequestsPending();
        List<CheckEntry> entries = new ArrayList<>();
        if (late > 0) {
            entries.add(new CheckEntry(null, "Late registration requests", late + " waiting"));
        }
        if (changes > 0) {
            entries.add(new CheckEntry(null, "Course change requests", changes + " waiting"));
        }
        if (resultChanges > 0) {
            entries.add(new CheckEntry(null, "Result change requests", resultChanges + " waiting"));
        }
        int total = late + changes + resultChanges;
        if (total == 0) {
            return new CheckItem("approvals", DONE, 0, title, "Nothing is waiting for approval.", link, List.of());
        }
        String message = plural(total, "request is", "requests are") + " still waiting for a decision. Decide them before closing.";
        return new CheckItem("approvals", BLOCKING, total, title, message, approvalsLink(late + changes), entries);
    }

    /** "Fix this" opens the first kind that is waiting: registration requests, else Results → Change requests. */
    static String approvalsLink(int registrationRequests) {
        if (registrationRequests > 0) {
            return "/staff/registration/approvals";
        }
        return "/staff/results/changes";
    }

    // ---------------------------------------------------------------- warnings

    static CheckItem incomplete(Facts facts) {
        String title = "Incomplete grades";
        String link = "/staff/results/changes";
        if (facts.results() == null) {
            return new CheckItem("incomplete", WARNING, 0, title, "Incomplete grades" + TRY_AGAIN, link, List.of());
        }
        List<CheckEntry> entries = new ArrayList<>();
        for (OpenIncomplete incomplete : facts.results().incompletes()) {
            String label = incomplete.fullName() + " · " + incomplete.matricNumber();
            entries.add(new CheckEntry(incomplete.studentId(), label, incomplete.courseCode() + ": Incomplete (I)"));
        }
        if (entries.isEmpty()) {
            return new CheckItem("incomplete", DONE, 0, title, "No Incomplete grades are open.", link, List.of());
        }
        String message = plural(entries.size(), "Incomplete grade is", "Incomplete grades are")
                + " still open. Each becomes a carry-over when the semester closes; a later result change still replaces it.";
        return new CheckItem("incomplete", WARNING, entries.size(), title, message, link, limited(entries));
    }

    /** Only the count of students: the fee split is never shown to university staff. */
    static CheckItem unpaid(Facts facts) {
        String title = "Registered but not paid";
        String link = "/staff/payments?semesterId=" + facts.semesterId() + "&status=NOT_PAID";
        Integer notPaid = null;
        if (facts.registration() != null) {
            notPaid = facts.registration().registeredNotPaid();
        }
        if (notPaid == null) {
            return new CheckItem("unpaid", WARNING, 0, title, "Payments" + TRY_AGAIN, link, List.of());
        }
        if (notPaid == 0) {
            return new CheckItem("unpaid", DONE, 0, title, "Every registered student has paid.", link, List.of());
        }
        String message = plural(notPaid, "student registered but has", "students registered but have")
                + " not paid. They cannot register next semester until they pay.";
        return new CheckItem("unpaid", WARNING, notPaid, title, message, link, List.of());
    }

    static CheckItem upcoming(Facts facts) {
        String title = "Classes after the close";
        String link = "/staff/live";
        if (facts.live() == null || facts.tutorials() == null) {
            return new CheckItem("upcoming", WARNING, 0, title, "Live classes and tutorials" + TRY_AGAIN, link, List.of());
        }
        int classes = facts.live().classes();
        int tutorials = facts.tutorials().tutorials();
        if (classes + tutorials == 0) {
            return new CheckItem("upcoming", DONE, 0, title, "No live classes or tutorials are planned after today.", link, List.of());
        }
        List<CheckEntry> entries = new ArrayList<>();
        for (String course : facts.live().courses()) {
            entries.add(new CheckEntry(null, course, "Live classes"));
        }
        for (String centre : facts.tutorials().centres()) {
            entries.add(new CheckEntry(null, centre, "Tutorials"));
        }
        String message = plural(classes, "live class", "live classes") + " and " + plural(tutorials, "tutorial", "tutorials")
                + " are planned after " + SessionDates.DAY.format(facts.closeDay()) + ". They will be cancelled and students told.";
        return new CheckItem("upcoming", WARNING, classes + tutorials, title, message, link, limited(entries));
    }

    // ---------------------------------------------------------------- what the close will do

    /** The preview's counts, from the facts; students and staff to tell are counted by the caller. */
    public static Effects planned(Facts facts, int studentsTold, int staffTold) {
        int registered = 0;
        int courses = 0;
        if (facts.registration() != null) {
            registered = facts.registration().registered();
            courses = facts.registration().courses().size();
        }
        int liveClasses = 0;
        if (facts.live() != null) {
            liveClasses = facts.live().classes();
        }
        int tutorials = 0;
        if (facts.tutorials() != null) {
            tutorials = facts.tutorials().tutorials();
        }
        List<Outcome> outcomes = List.of();
        if (facts.results() != null) {
            outcomes = facts.results().outcomes();
        }
        return effects(registered, courses, liveClasses, tutorials, outcomes, studentsTold, staffTold);
    }

    /** The counts of a close (planned or done) with the standing, carry-over and graduation numbers from the outcomes. */
    public static Effects effects(int registered, int courses, int liveClasses, int tutorials, List<Outcome> outcomes, int studentsTold,
                                  int staffTold) {
        int carryStudents = 0;
        int carryCourses = 0;
        int probation = 0;
        int withdraw = 0;
        int eligible = 0;
        for (Outcome outcome : outcomes) {
            if (!outcome.carryOvers().isEmpty()) {
                carryStudents++;
                carryCourses += outcome.carryOvers().size();
            }
            if ("PROBATION".equals(outcome.standing())) {
                probation++;
            }
            if ("WITHDRAW".equals(outcome.standing())) {
                withdraw++;
            }
            if ("ELIGIBLE".equals(outcome.graduation())) {
                eligible++;
            }
        }
        return new Effects(
                registered,
                courses,
                liveClasses,
                tutorials,
                carryStudents,
                carryCourses,
                probation,
                withdraw,
                eligible,
                studentsTold,
                staffTold);
    }

    // ---------------------------------------------------------------- words

    /** "1 course", "3 courses". */
    static String plural(int count, String one, String many) {
        if (count == 1) {
            return count + " " + one;
        }
        return count + " " + many;
    }

    private static List<CheckEntry> limited(List<CheckEntry> entries) {
        if (entries.size() <= LIST_LIMIT) {
            return entries;
        }
        return entries.subList(0, LIST_LIMIT);
    }
}
