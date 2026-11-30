package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.AssessmentDtos.CriterionView;
import com.odel.assessment.dto.MarkingDtos.*;
import com.odel.assessment.dto.PeerDtos.CentreFacilitator;
import com.odel.assessment.dto.PeerDtos.CourseStudent;
import com.odel.assessment.entity.*;
import com.odel.assessment.repository.*;
import com.odel.assessment.service.CourseAccess.CourseSeat;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Assignment marking (MK-00 … MK-08b): what each marker has to mark, the groups by centre, the submissions list with filters, the
 * marking screen with the rubric, marking and remarking (audited after release), releasing marks, and the originality report with
 * the lecturer's decision.
 */
@Service
public class MarkingService {
    private final AssessmentRepository assessments;
    private final SubmissionRepository submissions;
    private final SubmissionMarkRepository submissionMarks;
    private final SubmissionSourceRepository sources;
    private final RubricLevelRepository levels;
    private final ExtensionRepository extensions;
    private final CourseAccess access;
    private final AssessmentService assessmentService;
    private final OriginalityService originality;
    private final PeerClient peers;
    private final StorageService storage;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public MarkingService(AssessmentRepository assessments, SubmissionRepository submissions, SubmissionMarkRepository submissionMarks,
                          SubmissionSourceRepository sources, RubricLevelRepository levels, ExtensionRepository extensions, CourseAccess access,
                          AssessmentService assessmentService, OriginalityService originality, PeerClient peers, StorageService storage,
                          Notifier notifier, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.submissions = submissions;
        this.submissionMarks = submissionMarks;
        this.sources = sources;
        this.levels = levels;
        this.extensions = extensions;
        this.access = access;
        this.assessmentService = assessmentService;
        this.originality = originality;
        this.peers = peers;
        this.storage = storage;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ MK-00 my marking

    /** One row per published assignment and group the caller marks (the lecturer: every group with work). */
    public MarkingList myMarking(CurrentUser cu) {
        CourseAccess.Term term = access.currentTerm();
        Map<UUID, CourseSeat> markerSeats = new HashMap<>();
        for (CourseSeat seat : access.myCourses(cu)) {
            if (seat.seat() != CourseAccess.Seat.VIEWER) {
                markerSeats.put(seat.courseId(), seat);
            }
        }
        if (markerSeats.isEmpty()) {
            return new MarkingList(List.of());
        }
        List<Assessment> assignments = new ArrayList<>();
        for (Assessment assessment : assessments.publishedForCourses(markerSeats.keySet(), term.semesterId())) {
            if (!assessment.isQuiz()) {
                assignments.add(assessment);
            }
        }
        List<UUID> ids = new ArrayList<>();
        for (Assessment assignment : assignments) {
            ids.add(assignment.getId());
        }
        Map<String, int[]> perGroup = new LinkedHashMap<>();
        Map<String, String> centreNames = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Submission submission : submissions.forAssessments(ids)) {
                String key = submission.getAssessmentId() + "|" + submission.getCentreId();
                centreNames.put(key, submission.getCentreName());
                count(perGroup.computeIfAbsent(key, k -> new int[5]), submission);
            }
        }
        List<MarkingItem> items = new ArrayList<>();
        for (Assessment assignment : assignments) {
            CourseSeat seat = markerSeats.get(assignment.getCourseId());
            for (Map.Entry<String, int[]> group : perGroup.entrySet()) {
                String[] parts = group.getKey().split("\\|");
                if (!parts[0].equals(assignment.getId().toString())) {
                    continue;
                }
                UUID centreId = parts[1].equals("null") ? null : UUID.fromString(parts[1]);
                if (!seat.marks(centreId)) {
                    continue;
                }
                items.add(markingItem(assignment, centreId, centreNames.get(group.getKey()), group.getValue()));
            }
        }
        return new MarkingList(items);
    }

    /** counts: submitted, marked (or released), to mark, on hold, late. */
    private static void count(int[] counts, Submission submission) {
        counts[0]++;
        if (submission.getStatus() == Submission.Status.SUBMITTED) {
            counts[2]++;
        } else {
            counts[1]++;
        }
        if (submission.onHold()) {
            counts[3]++;
        }
        if (submission.isLate()) {
            counts[4]++;
        }
    }

    private static MarkingItem markingItem(Assessment assignment, UUID centreId, String centreName, int[] counts) {
        String status = counts[2] > 0 ? "TO_MARK" : "DONE";
        return new MarkingItem(assignment.getId(), assignment.getTitle(), assignment.getCourseCode(), assignment.getCourseTitle(), centreId,
                centreName, counts[0], counts[1], counts[2], counts[3], counts[4], assignment.getMarkingDueOn(), status);
    }

    // ------------------------------------------------------------------ MK-08 groups

    /** One row per centre: its facilitator, students, submitted, marked, on hold, late, average mark, and whether it is behind. */
    public GroupList groups(CurrentUser cu, UUID assessmentId) {
        Assessment assignment = assignment(assessmentId);
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        List<CourseStudent> classList = peers.classList(assignment.getCourseId(), assignment.getSemesterId());
        Map<UUID, String> facilitatorNames = assessmentService.staffNames("FACILITATOR");
        Map<UUID, UUID> facilitatorByCentre = new HashMap<>();
        for (CentreFacilitator facilitator : seat.facilitators()) {
            facilitatorByCentre.put(facilitator.centreId(), facilitator.userId());
        }
        Map<UUID, String> centreNames = new TreeMap<>();
        Map<UUID, Integer> students = new HashMap<>();
        for (CourseStudent student : classList) {
            if (student.centreId() != null && seat.marksOrViews(student.centreId())) {
                centreNames.put(student.centreId(), student.centreName());
                students.merge(student.centreId(), 1, Integer::sum);
            }
        }
        Map<UUID, List<Submission>> byCentre = new HashMap<>();
        for (Submission submission : submissions.forAssessment(assignment.getId())) {
            byCentre.computeIfAbsent(submission.getCentreId(), id -> new ArrayList<>()).add(submission);
        }
        boolean pastMarkingDue = assignment.getMarkingDueOn() != null && LocalDate.now(clock.withZone(Labels.LAGOS)).isAfter(assignment.getMarkingDueOn());
        List<GroupRow> rows = new ArrayList<>();
        for (Map.Entry<UUID, String> centre : centreNames.entrySet()) {
            List<Submission> list = byCentre.getOrDefault(centre.getKey(), List.of());
            String facilitator = facilitatorNames.get(facilitatorByCentre.get(centre.getKey()));
            rows.add(groupRow(centre.getKey(), centre.getValue(), facilitator, students.get(centre.getKey()), list, assignment, pastMarkingDue));
        }
        rows.sort(Comparator.comparing(GroupRow::centreName, Comparator.nullsLast(Comparator.naturalOrder())));
        return new GroupList(rows);
    }

    private static GroupRow groupRow(UUID centreId, String centreName, String facilitator, int students, List<Submission> list,
                                     Assessment assignment, boolean pastMarkingDue) {
        int[] counts = new int[5];
        BigDecimal markTotal = BigDecimal.ZERO;
        int withMark = 0;
        for (Submission submission : list) {
            count(counts, submission);
            if (submission.getFinalMark() != null) {
                markTotal = markTotal.add(submission.getFinalMark());
                withMark++;
            }
        }
        BigDecimal average = null;
        if (withMark > 0) {
            average = markTotal.divide(BigDecimal.valueOf(withMark), 1, RoundingMode.HALF_UP);
        }
        boolean behind = pastMarkingDue && counts[2] > 0;
        return new GroupRow(centreId, centreName, facilitator, students, counts[0], counts[1], counts[3], counts[4], average,
                assignment.getMarkingDueOn(), behind);
    }

    // ------------------------------------------------------------------ MK-01 submissions

    /**
     * MK-01: the submissions with a filter. NOT_MARKED, MARKED, LATE, FLAGGED and RELEASED are filtered and paged in the database;
     * ALL and NOT_SUBMITTED page through the class list (from registration-service) and read only that page's submissions.
     */
    public SubmissionPage list(CurrentUser cu, UUID assessmentId, String filter, UUID centreId, String search, int page, int size) {
        Assessment assignment = assignment(assessmentId);
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        List<CourseStudent> classList = peers.classList(assignment.getCourseId(), assignment.getSemesterId());
        Set<UUID> centres = visibleCentres(seat, classList, centreId);
        String chosen = filter == null ? "ALL" : filter.trim().toUpperCase(Locale.ROOT);
        int pageSize = Paging.size(size);
        int pageNumber = Math.max(page, 0);
        SubmissionCounts counts = counts(assignment, classList, centres);
        if (chosen.equals("ALL") || chosen.equals("NOT_SUBMITTED")) {
            return classListPage(assignment, classList, centres, chosen, search, pageNumber, pageSize, counts);
        }
        if (centres.isEmpty()) {
            return new SubmissionPage(List.of(), pageNumber, pageSize, 0, counts);
        }
        String like = like(search);
        Page<Submission> found = submissions.filtered(assignment.getId(), centres, like, chosen, PageRequest.of(pageNumber, pageSize));
        Map<UUID, Extension> extended = approvedExtensions(assignment.getId());
        List<SubmissionRow> rows = new ArrayList<>();
        for (Submission submission : found.getContent()) {
            rows.add(row(submission, null, extended.get(submission.getStudentId())));
        }
        return new SubmissionPage(rows, found.getNumber(), found.getSize(), found.getTotalElements(), counts);
    }

    /** The centres whose students the caller sees: a facilitator his own; one centre when asked for. */
    private static Set<UUID> visibleCentres(CourseSeat seat, List<CourseStudent> classList, UUID centreId) {
        Set<UUID> centres = new HashSet<>();
        for (CourseStudent student : classList) {
            if (student.centreId() != null && seat.marksOrViews(student.centreId())) {
                centres.add(student.centreId());
            }
        }
        if (centreId != null) {
            if (!centres.contains(centreId)) {
                return Set.of();
            }
            return Set.of(centreId);
        }
        return centres;
    }

    private SubmissionPage classListPage(Assessment assignment, List<CourseStudent> classList, Set<UUID> centres, String filter, String search,
                                         int page, int size, SubmissionCounts counts) {
        Set<UUID> submitted = new HashSet<>(submissions.studentsWhoSubmitted(assignment.getId()));
        String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<CourseStudent> matching = new ArrayList<>();
        for (CourseStudent student : classList) {
            if (!centres.contains(student.centreId())) {
                continue;
            }
            if (filter.equals("NOT_SUBMITTED") && submitted.contains(student.studentId())) {
                continue;
            }
            if (!needle.isEmpty() && !matches(student, needle)) {
                continue;
            }
            matching.add(student);
        }
        matching.sort(Comparator.comparing(CourseStudent::fullName, Comparator.nullsLast(Comparator.naturalOrder())));
        int from = Math.min(page * size, matching.size());
        int to = Math.min(from + size, matching.size());
        List<CourseStudent> pageStudents = matching.subList(from, to);
        List<UUID> ids = new ArrayList<>();
        for (CourseStudent student : pageStudents) {
            ids.add(student.studentId());
        }
        Map<UUID, Submission> byStudent = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Submission submission : submissions.forStudents(List.of(assignment.getId()), ids)) {
                byStudent.put(submission.getStudentId(), submission);
            }
        }
        Map<UUID, Extension> extended = approvedExtensions(assignment.getId());
        List<SubmissionRow> rows = new ArrayList<>();
        for (CourseStudent student : pageStudents) {
            rows.add(row(byStudent.get(student.studentId()), student, extended.get(student.studentId())));
        }
        return new SubmissionPage(rows, page, size, matching.size(), counts);
    }

    private static boolean matches(CourseStudent student, String needle) {
        String name = student.fullName() == null ? "" : student.fullName().toLowerCase(Locale.ROOT);
        String matric = student.matricNumber() == null ? "" : student.matricNumber().toLowerCase(Locale.ROOT);
        return name.contains(needle) || matric.contains(needle);
    }

    private static String like(String search) {
        if (search == null || search.isBlank()) {
            return "";
        }
        return "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
    }

    private SubmissionCounts counts(Assessment assignment, List<CourseStudent> classList, Set<UUID> centres) {
        long submitted = 0;
        long notMarked = 0;
        long marked = 0;
        long late = 0;
        long flagged = 0;
        long released = 0;
        for (Submission submission : submissions.forAssessment(assignment.getId())) {
            if (!centres.contains(submission.getCentreId())) {
                continue;
            }
            submitted++;
            if (submission.getStatus() == Submission.Status.SUBMITTED) {
                notMarked++;
            }
            if (submission.getStatus() == Submission.Status.MARKED) {
                marked++;
            }
            if (submission.getStatus() == Submission.Status.RELEASED) {
                released++;
            }
            if (submission.isLate()) {
                late++;
            }
            if (submission.isFlagged()) {
                flagged++;
            }
        }
        long students = 0;
        for (CourseStudent student : classList) {
            if (centres.contains(student.centreId())) {
                students++;
            }
        }
        return new SubmissionCounts(submitted, notMarked, marked, late, flagged, released, Math.max(0, students - submitted));
    }

    private Map<UUID, Extension> approvedExtensions(UUID assessmentId) {
        Map<UUID, Extension> out = new HashMap<>();
        for (Extension extension : extensions.forAssessment(assessmentId)) {
            if (extension.getStatus() == Extension.Status.APPROVED) {
                out.put(extension.getStudentId(), extension);
            }
        }
        return out;
    }

    private static SubmissionRow row(Submission submission, CourseStudent fromClassList, Extension extension) {
        Instant extensionTo = extension == null ? null : extension.getNewDueAt();
        if (submission == null) {
            StudentRef student = new StudentRef(fromClassList.studentId(), fromClassList.matricNumber(), fromClassList.fullName(), fromClassList.centreName());
            return new SubmissionRow(null, student, null, null, false, extensionTo, "NOT_SUBMITTED", "Not submitted", null, null, null, false, false);
        }
        StudentRef student = new StudentRef(submission.getStudentId(), submission.getMatricNumber(), submission.getFullName(), submission.getCentreName());
        return new SubmissionRow(submission.getId(), student, submission.getSubmittedAt(), Labels.at(submission.getSubmittedAt()), submission.isLate(),
                extensionTo, submission.getStatus().name(), statusLabel(submission), submission.getMark(), submission.getFinalMark(),
                submission.getSimilarityPercent(), submission.isFlagged(), submission.onHold());
    }

    static String statusLabel(Submission submission) {
        if (submission.onHold()) {
            return "On hold · originality review";
        }
        if (submission.getStatus() == Submission.Status.RELEASED) {
            return "Released";
        }
        if (submission.getStatus() == Submission.Status.MARKED) {
            return "Marked";
        }
        if (submission.isLate()) {
            return "Submitted late · to mark";
        }
        return "To mark";
    }

    // ------------------------------------------------------------------ MK-02 one submission

    /** The marking screen: the file link, the rubric with the levels chosen so far, feedback and the originality summary. */
    public SubmissionDetail detail(CurrentUser cu, UUID submissionId) {
        Submission submission = submission(submissionId);
        Assessment assignment = assignment(submission.getAssessmentId());
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        requireSees(seat, submission);
        return detailView(assignment, submission);
    }

    private SubmissionDetail detailView(Assessment assignment, Submission submission) {
        Map<UUID, SubmissionMark> chosen = new HashMap<>();
        for (SubmissionMark mark : submissionMarks.forSubmission(submission.getId())) {
            chosen.put(mark.getCriterionId(), mark);
        }
        List<CriterionMark> rubric = new ArrayList<>();
        for (CriterionView criterion : assessmentService.rubricOf(assignment.getId())) {
            List<LevelView> levelViews = new ArrayList<>();
            for (com.odel.assessment.dto.AssessmentDtos.LevelView level : criterion.levels()) {
                levelViews.add(new LevelView(level.id(), level.label(), level.marks()));
            }
            SubmissionMark mark = chosen.get(criterion.id());
            UUID levelId = mark == null ? null : mark.getLevelId();
            String comment = mark == null ? null : mark.getComment();
            rubric.add(new CriterionMark(criterion.id(), criterion.title(), criterion.maxMarks(), levelViews, levelId, comment));
        }
        FileView file = new FileView(submission.getFileName(), submission.getSizeBytes(), storage.presignGet(submission.getFileKey(), Duration.ofMinutes(10)));
        StudentRef student = new StudentRef(submission.getStudentId(), submission.getMatricNumber(), submission.getFullName(), submission.getCentreName());
        OriginalitySummary summary = new OriginalitySummary(submission.getOriginalityStatus(), submission.getSimilarityPercent(), submission.isFlagged(),
                submission.getOriginalityDecision());
        AssessmentRef ref = new AssessmentRef(assignment.getId(), assignment.getTitle(), assignment.getTotalMarks(), assignment.getLatePenaltyPercent());
        return new SubmissionDetail(submission.getId(), ref, student, submission.getSubmittedAt(), Labels.at(submission.getSubmittedAt()),
                submission.isLate(), submission.getVersion(), submission.getReceiptCode(), file, submission.getStatus().name(), rubric,
                submission.getFeedback(), submission.getMark(), submission.getPenalty(), submission.getFinalMark(), submission.getMarkedByName(), summary);
    }

    /** Marks a submission with the rubric (lecturer, or the facilitator of the student's centre). After release a reason is needed. */
    public SubmissionDetail mark(CurrentUser cu, UUID submissionId, MarkIn in) {
        Submission found = submission(submissionId);
        Assessment assignment = assignment(found.getAssessmentId());
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        CourseAccess.requireMarker(seat, found.getCentreId(), found.getFullName(), found.getCentreName());
        boolean released = found.getStatus() == Submission.Status.RELEASED;
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (released && reason.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "reason_needed", "This mark is already released. Give a reason for the change; it is logged and the student is told.",
                    Map.of("reason", "Give a reason for the change."));
        }
        Map<UUID, RubricLevel> chosen = chosenLevels(assignment, in);
        AuditService.Actor actor = access.actor(cu);
        BigDecimal before = found.getFinalMark();
        Submission saved = tx.execute(status -> saveMark(submissionId, assignment, chosen, in, actor));
        recordMarking(actor, assignment, saved, released, before, reason);
        return detailView(assignment, saved);
    }

    /** Every rubric line needs one of its own levels. */
    private Map<UUID, RubricLevel> chosenLevels(Assessment assignment, MarkIn in) {
        Map<UUID, RubricLevel> levelsById = new HashMap<>();
        for (RubricLevel level : levels.forAssessment(assignment.getId())) {
            levelsById.put(level.getId(), level);
        }
        Map<UUID, RubricLevel> chosen = new HashMap<>();
        if (in != null && in.criteria() != null) {
            for (CriterionIn criterion : in.criteria()) {
                RubricLevel level = levelsById.get(criterion.levelId());
                if (level != null && level.getCriterionId().equals(criterion.criterionId())) {
                    chosen.put(criterion.criterionId(), level);
                }
            }
        }
        int lines = assessmentService.rubricOf(assignment.getId()).size();
        if (chosen.size() != lines) {
            throw ApiException.badRequest("invalid", "Choose a level for every line of the rubric.");
        }
        return chosen;
    }

    private Submission saveMark(UUID submissionId, Assessment assignment, Map<UUID, RubricLevel> chosen, MarkIn in, AuditService.Actor actor) {
        Submission submission = submission(submissionId);
        submissionMarks.deleteForSubmission(submission.getId());
        submissionMarks.flush();
        Map<UUID, String> comments = new HashMap<>();
        for (CriterionIn criterion : in.criteria()) {
            if (criterion.comment() != null && !criterion.comment().isBlank()) {
                comments.put(criterion.criterionId(), criterion.comment().trim());
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        List<SubmissionMark> rows = new ArrayList<>();
        for (Map.Entry<UUID, RubricLevel> entry : chosen.entrySet()) {
            SubmissionMark mark = new SubmissionMark();
            mark.setId(UUID.randomUUID());
            mark.setSubmissionId(submission.getId());
            mark.setCriterionId(entry.getKey());
            mark.setLevelId(entry.getValue().getId());
            mark.setMarks(entry.getValue().getMarks());
            mark.setComment(comments.get(entry.getKey()));
            rows.add(mark);
            total = total.add(entry.getValue().getMarks());
        }
        submissionMarks.saveAll(rows);
        BigDecimal penalty = BigDecimal.ZERO.setScale(2);
        if (submission.isLate()) {
            penalty = Rollup.latePenalty(assignment.getTotalMarks(), assignment.getLatePenaltyPercent());
        }
        submission.setMark(total);
        submission.setPenalty(penalty);
        submission.setFinalMark(Rollup.afterPenalty(total, penalty));
        submission.setFeedback(in.feedback() == null ? null : in.feedback().trim());
        submission.setMarkedById(actor.userId());
        submission.setMarkedByName(actor.name());
        submission.setMarkedAt(clock.instant());
        if (submission.getStatus() == Submission.Status.SUBMITTED) {
            submission.setStatus(Submission.Status.MARKED);
        }
        submissions.save(submission);
        return submission;
    }

    private void recordMarking(AuditService.Actor actor, Assessment assignment, Submission submission, boolean released, BigDecimal before, String reason) {
        String what = assignment.getCourseCode() + " " + assignment.getTitle() + " for " + submission.getFullName();
        if (!released) {
            tx.executeWithoutResult(status -> audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_MARKED", "submission",
                    submission.getId(), actor.name() + " marked " + what + ": " + Labels.mark(submission.getFinalMark()), null,
                    Map.of("finalMark", Labels.mark(submission.getFinalMark())))));
            return;
        }
        Map<String, Object> old = new LinkedHashMap<>();
        old.put("finalMark", Labels.mark(before));
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("finalMark", Labels.mark(submission.getFinalMark()));
        now.put("reason", reason);
        tx.executeWithoutResult(status -> audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_REMARKED", "submission",
                submission.getId(), actor.name() + " changed the released mark of " + what + ": " + Labels.mark(before) + " → "
                + Labels.mark(submission.getFinalMark()) + " (" + reason + ")", old, now)));
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("courseCode", assignment.getCourseCode());
        vars.put("title", assignment.getTitle());
        vars.put("oldMark", Labels.mark(before));
        vars.put("newMark", Labels.mark(submission.getFinalMark()));
        vars.put("totalMarks", Labels.mark(assignment.getTotalMarks()));
        vars.put("reason", reason);
        notifier.toStudents(List.of(new Notifier.ToStudent(submission.getStudentId(), submission.getUserId(), "assessment.mark_changed", vars,
                Notifier.studentLink(assignment.getId()))));
    }

    // ------------------------------------------------------------------ MK-01c release

    /** Preview (confirm false) or release every marked submission not on hold; students are told. */
    public ReleaseResult release(CurrentUser cu, UUID assessmentId, ReleaseIn in) {
        Assessment assignment = assignment(assessmentId);
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        CourseAccess.requireLecturer(seat);
        List<Submission> all = submissions.forAssessment(assignment.getId());
        int willRelease = 0;
        int onHold = 0;
        int notMarked = 0;
        for (Submission submission : all) {
            if (submission.getStatus() == Submission.Status.SUBMITTED) {
                notMarked++;
            } else if (submission.getStatus() == Submission.Status.MARKED && submission.onHold()) {
                onHold++;
            } else if (submission.getStatus() == Submission.Status.MARKED) {
                willRelease++;
            }
        }
        boolean confirmed = in != null && Boolean.TRUE.equals(in.confirm());
        if (!confirmed) {
            return new ReleaseResult(willRelease, onHold, notMarked, null);
        }
        AuditService.Actor actor = access.actor(cu);
        List<Submission> released = tx.execute(status -> releaseMarked(assignment, actor));
        tellReleased(assignment, released);
        return new ReleaseResult(null, onHold, null, released.size());
    }

    private List<Submission> releaseMarked(Assessment assignment, AuditService.Actor actor) {
        Instant now = clock.instant();
        List<Submission> released = new ArrayList<>();
        for (Submission submission : submissions.forAssessment(assignment.getId())) {
            if (submission.getStatus() == Submission.Status.MARKED && !submission.onHold()) {
                submission.setStatus(Submission.Status.RELEASED);
                submission.setReleasedAt(now);
                released.add(submission);
            }
        }
        submissions.saveAll(released);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_MARKS_RELEASED", "assessment", assignment.getId(),
                actor.name() + " released " + Labels.plural(released.size(), "mark", "marks") + " for " + assignment.getCourseCode() + " "
                        + assignment.getTitle(), null, Map.of("released", released.size())));
        return released;
    }

    private void tellReleased(Assessment assignment, List<Submission> released) {
        List<Notifier.ToStudent> messages = new ArrayList<>();
        for (Submission submission : released) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("courseCode", assignment.getCourseCode());
            vars.put("title", assignment.getTitle());
            vars.put("mark", Labels.mark(submission.getFinalMark()));
            vars.put("totalMarks", Labels.mark(assignment.getTotalMarks()));
            messages.add(new Notifier.ToStudent(submission.getStudentId(), submission.getUserId(), "assessment.marks_released", vars,
                    Notifier.studentLink(assignment.getId())));
        }
        notifier.toStudents(messages);
    }

    // ------------------------------------------------------------------ MK-03 originality

    /** The originality report (staff only): percent, top sources and matching passages, and the lecturer's decision. */
    public OriginalityReport originality(CurrentUser cu, UUID submissionId) {
        Submission submission = submission(submissionId);
        Assessment assignment = assignment(submission.getAssessmentId());
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        requireSees(seat, submission);
        return report(submission);
    }

    private OriginalityReport report(Submission submission) {
        List<SubmissionSource> top = sources.forSubmission(submission.getId());
        List<Source> sourceViews = new ArrayList<>();
        for (SubmissionSource source : top) {
            sourceViews.add(new Source(source.getLabel(), source.getPercent(), source.getSessionName()));
        }
        List<Passage> passages = new ArrayList<>();
        for (String[] passage : originality.passages(submission.getId(), top)) {
            passages.add(new Passage(passage[0], passage[1]));
        }
        return new OriginalityReport(submission.getOriginalityStatus(), submission.getSimilarityPercent(), submission.isFlagged(),
                submission.getCheckedAt(), sourceViews, passages, submission.getOriginalityDecision(), submission.getOriginalityNote());
    }

    /** The lecturer clears a flagged upload (its mark can be released) or keeps it on hold. Audited. */
    public OriginalityReport decide(CurrentUser cu, UUID submissionId, OriginalityIn in) {
        Submission found = submission(submissionId);
        Assessment assignment = assignment(found.getAssessmentId());
        CourseAccess.requireLecturer(access.seat(cu, assignment.getCourseId()));
        String decision = in == null || in.decision() == null ? "" : in.decision().trim().toUpperCase(Locale.ROOT);
        if (!decision.equals("CLEAR") && !decision.equals("HOLD")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose Clear or Keep on hold.", Map.of("decision", "Choose Clear or Keep on hold."));
        }
        boolean clear = decision.equals("CLEAR");
        String note = in.note() == null ? null : in.note().trim();
        AuditService.Actor actor = access.actor(cu);
        Submission saved = tx.execute(status -> saveDecision(submissionId, assignment, clear, note, actor));
        return report(saved);
    }

    private Submission saveDecision(UUID submissionId, Assessment assignment, boolean clear, String note, AuditService.Actor actor) {
        Submission submission = submission(submissionId);
        String stored = "HELD";
        String verb = " kept on hold ";
        if (clear) {
            stored = "CLEARED";
            verb = " cleared ";
        }
        submission.setOriginalityDecision(stored);
        submission.setOriginalityNote(note);
        submissions.save(submission);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_ORIGINALITY_DECIDED", "submission", submission.getId(),
                actor.name() + verb + submission.getFullName() + "'s " + assignment.getTitle() + " (" + submission.getSimilarityPercent() + "% similar)",
                null, Map.of("decision", stored)));
        return submission;
    }

    /** MK-03b: every flagged upload of the course waiting for a decision or kept on hold. */
    public OnHoldList onHold(CurrentUser cu, UUID courseId) {
        access.seat(cu, courseId);
        List<Submission> flagged = submissions.flaggedInCourse(courseId);
        List<UUID> ids = new ArrayList<>();
        Set<UUID> assessmentIds = new HashSet<>();
        for (Submission submission : flagged) {
            ids.add(submission.getId());
            assessmentIds.add(submission.getAssessmentId());
        }
        Map<UUID, String> topSources = new HashMap<>();
        Map<UUID, String> titles = new HashMap<>();
        if (!ids.isEmpty()) {
            for (SubmissionSource source : sources.topSources(ids)) {
                topSources.put(source.getSubmissionId(), source.getLabel());
            }
            for (Assessment assessment : assessments.findAllInTenant(assessmentIds)) {
                titles.put(assessment.getId(), assessment.getTitle());
            }
        }
        List<OnHoldItem> items = new ArrayList<>();
        for (Submission submission : flagged) {
            if ("CLEARED".equals(submission.getOriginalityDecision())) {
                continue;
            }
            String status = "HELD".equals(submission.getOriginalityDecision()) ? "Kept on hold" : "To review";
            StudentRef student = new StudentRef(submission.getStudentId(), submission.getMatricNumber(), submission.getFullName(), submission.getCentreName());
            items.add(new OnHoldItem(submission.getId(), titles.get(submission.getAssessmentId()), student, submission.getCentreName(),
                    submission.getSimilarityPercent(), topSources.get(submission.getId()), status));
        }
        return new OnHoldList(items);
    }

    // ------------------------------------------------------------------ helpers

    private Submission submission(UUID id) {
        return submissions.findInTenant(id).orElseThrow(ApiException::notFound);
    }

    private Assessment assignment(UUID id) {
        Assessment assessment = assessments.findInTenant(id).orElseThrow(ApiException::notFound);
        if (assessment.isQuiz()) {
            throw ApiException.notFound();
        }
        return assessment;
    }

    /** A facilitator reads only his centres' work; everyone else with a seat reads all of it. */
    private static void requireSees(CourseSeat seat, Submission submission) {
        if (seat.marksOrViews(submission.getCentreId())) {
            return;
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "not_your_group",
                submission.getFullName() + " is in the " + submission.getCentreName() + " group. Only its facilitator or the lecturer marks it.");
    }
}
