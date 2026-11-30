package com.odel.academic.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.academic.client.IdentityClient;
import com.odel.academic.client.PaymentsClient;
import com.odel.academic.client.ResultsClient;
import com.odel.academic.client.StudentsClient;
import com.odel.academic.dto.CloseDtos.Outcome;
import com.odel.academic.dto.CloseDtos.SemesterFee;
import com.odel.academic.dto.CloseDtos.StudentRef;
import com.odel.academic.dto.GradingInternalDtos.GradingInForce;
import com.odel.academic.dto.GradingInternalDtos.ProgrammeRules;
import com.odel.academic.dto.NextSessionDtos.*;
import com.odel.academic.dto.SessionDtos.Registration;
import com.odel.academic.dto.SessionDtos.SemesterIn;
import com.odel.academic.dto.SessionDtos.SessionIn;
import com.odel.academic.dto.SessionDtos.SessionView;
import com.odel.academic.dto.StaffingDtos.CopyIn;
import com.odel.academic.dto.StaffingDtos.CopyResult;
import com.odel.academic.dto.StaffingDtos.Skipped;
import com.odel.academic.entity.*;
import com.odel.academic.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * B11: start the next session once the active session's 2nd semester is closed. Step 1 creates it as a draft with its dates and
 * fee and copies the staffing; step 2 shows what was copied (and what needs attention); step 3 previews the promotion; step 4
 * applies the promotion, makes the new session active and archives the old one. The promotion can be undone within 24 hours.
 */
@Service
public class NextSessionService {
    private static final Logger log = LoggerFactory.getLogger(NextSessionService.class);
    static final Duration UNDO_WINDOW = Duration.ofHours(24);
    private static final int MAX_PAGE_SIZE = 100;
    private static final int ATTENTION_LIMIT = 100;
    private final SessionRepository sessions;
    private final SemesterRepository semesters;
    private final PromotionRepository promotions;
    private final ProgrammeRepository programmes;
    private final CourseRepository courses;
    private final CourseProgrammeRepository offerings;
    private final CentreRepository centres;
    private final StaffAssignmentRepository assignments;
    private final SessionService sessionService;
    private final StaffingService staffing;
    private final GradingInForceService grading;
    private final ResultsClient results;
    private final StudentsClient students;
    private final PaymentsClient payments;
    private final IdentityClient identity;
    private final CloseNotifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;

    public NextSessionService(SessionRepository sessions, SemesterRepository semesters, PromotionRepository promotions, ProgrammeRepository programmes,
                              CourseRepository courses, CourseProgrammeRepository offerings, CentreRepository centres,
                              StaffAssignmentRepository assignments, SessionService sessionService, StaffingService staffing,
                              GradingInForceService grading, ResultsClient results, StudentsClient students, PaymentsClient payments,
                              IdentityClient identity, CloseNotifier notifier, AuditService audit, TransactionTemplate tx, ObjectMapper json,
                              Clock clock) {
        this.sessions = sessions;
        this.semesters = semesters;
        this.promotions = promotions;
        this.programmes = programmes;
        this.courses = courses;
        this.offerings = offerings;
        this.centres = centres;
        this.assignments = assignments;
        this.sessionService = sessionService;
        this.staffing = staffing;
        this.grading = grading;
        this.results = results;
        this.students = students;
        this.payments = payments;
        this.identity = identity;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- step 1: dates and fee

    /** The form: the active session, the draft if one was started, and suggested dates one year on. */
    public NextView form() {
        AcademicSession active = activeSession();
        List<Semester> activeSemesters = semestersOf(active.getId());
        Optional<AcademicSession> draft = tx.execute(status -> sessions.startedFrom(active.getId()));
        SessionView draftView = null;
        if (draft.isPresent()) {
            draftView = sessionService.get(draft.get().getId());
        }
        String reason = secondSemesterOpen(active, activeSemesters);
        return new NextView(
                sessionService.get(active.getId()),
                draftView,
                reason == null,
                reason,
                nextName(active.getName()),
                suggestedSemesters(activeSemesters),
                lastFee(activeSemesters));
    }

    /**
     * Creates the next session as a draft (or changes the draft's dates when it exists), copies the staffing the first time, and
     * sets the new 1st semester's fee (default: the last semester's). 409 while the active session's 2nd semester is open.
     */
    public NextView create(NextIn in, AuditService.Actor actor) {
        AcademicSession active = activeSession();
        List<Semester> activeSemesters = semestersOf(active.getId());
        String reason = secondSemesterOpen(active, activeSemesters);
        if (reason != null) {
            throw new ApiException(HttpStatus.CONFLICT, "second_semester_open", reason);
        }
        Map<String, String> problems = SessionDates.check(in.name(), in.semesters(), true);
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        SessionIn sessionIn = new SessionIn(in.name(), in.semesters(), false);
        Optional<AcademicSession> draft = tx.execute(status -> sessions.startedFrom(active.getId()));
        UUID draftId;
        if (draft.isPresent()) {
            draftId = draft.get().getId();
            sessionService.update(draftId, sessionIn, actor);
        } else {
            draftId = sessionService.create(sessionIn, actor).id();
            CopyResult copied = staffing.copy(new CopyIn(active.getId(), draftId), actor);
            markStartedFrom(draftId, active.getId(), copied);
        }
        setFirstSemesterFee(draftId, in.fee(), activeSemesters, actor);
        return form();
    }

    private void markStartedFrom(UUID draftId, UUID fromId, CopyResult copied) {
        String copySummary = toJson(copied);
        tx.executeWithoutResult(status -> {
            AcademicSession draft = sessions.findById(draftId).orElseThrow();
            draft.setStartedFromSessionId(fromId);
            draft.setCopySummary(copySummary);
            sessions.save(draft);
        });
    }

    private void setFirstSemesterFee(UUID draftId, BigDecimal fee, List<Semester> activeSemesters, AuditService.Actor actor) {
        BigDecimal amount = fee;
        if (amount == null) {
            FeeView last = lastFee(activeSemesters);
            if (last == null) {
                return;
            }
            amount = last.amount();
        }
        for (Semester semester : semestersOf(draftId)) {
            if (semester.getNumber() == 1) {
                payments.setFee(semester.getId(), amount, actor.name());
            }
        }
    }

    // ---------------------------------------------------------------- step 2: what was copied

    /** What the draft has from the previous session: courses by level, the staffing copied, what needs attention, grading, roles. */
    public CopyReview copyReview(UUID sessionId) {
        AcademicSession session = startedSession(sessionId);
        AcademicSession from = sessionOf(session.getStartedFromSessionId());
        List<Course> offered = offeredCourses();
        List<StaffAssignment> staffList = tx.execute(status -> assignments.findBySessionId(session.getId()));
        List<AttentionItem> attention = needsAttention(offered, staffList);
        CopyResult copied = copyResult(session.getCopySummary());
        int totalAttention = attention.size();
        if (attention.size() > ATTENTION_LIMIT) {
            attention = attention.subList(0, ATTENTION_LIMIT);
        }
        return new CopyReview(
                named(session),
                named(from),
                offered.size(),
                coursesByLevel(offered),
                staffingCopy(copied, staffList),
                totalAttention,
                attention,
                gradingLabel(session.getId()),
                rolesLabel(),
                "/staff/academic/staffing?sessionId=" + session.getId());
    }

    /** Catalogue courses offered to at least one programme: they run every session. */
    private List<Course> offeredCourses() {
        return tx.execute(status -> {
            Set<UUID> offeredIds = new HashSet<>();
            for (CourseProgramme link : offerings.findAll()) {
                offeredIds.add(link.getCourseId());
            }
            List<Course> out = new ArrayList<>();
            for (Course course : courses.sorted()) {
                if (offeredIds.contains(course.getId())) {
                    out.add(course);
                }
            }
            return out;
        });
    }

    static List<LevelCourses> coursesByLevel(List<Course> offered) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Course course : offered) {
            String key = course.getLevel() + "/" + course.getSemester();
            counts.merge(key, 1, Integer::sum);
        }
        List<LevelCourses> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String[] parts = entry.getKey().split("/");
            out.add(new LevelCourses(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), entry.getValue()));
        }
        return out;
    }

    /** Courses with no lecturer and centres with no coordinator in the new session: shown, never blocking. */
    private List<AttentionItem> needsAttention(List<Course> offered, List<StaffAssignment> staffList) {
        Set<UUID> withLecturer = new HashSet<>();
        Set<UUID> withCoordinator = new HashSet<>();
        for (StaffAssignment assignment : staffList) {
            if (assignment.getKind() == StaffAssignment.Kind.LECTURER) {
                withLecturer.add(assignment.getCourseId());
            }
            if (assignment.getKind() == StaffAssignment.Kind.COORDINATOR) {
                withCoordinator.add(assignment.getCentreId());
            }
        }
        List<AttentionItem> out = new ArrayList<>();
        for (Course course : offered) {
            if (!withLecturer.contains(course.getId())) {
                out.add(new AttentionItem("COURSE", course.getId(), course.getCode() + " " + course.getTitle(), "No lecturer"));
            }
        }
        List<Centre> centreList = tx.execute(status -> centres.sorted());
        for (Centre centre : centreList) {
            if (!withCoordinator.contains(centre.getId())) {
                out.add(new AttentionItem("CENTRE", centre.getId(), centre.getName(), "No coordinator"));
            }
        }
        return out;
    }

    static StaffingCopy staffingCopy(CopyResult copied, List<StaffAssignment> staffList) {
        int lecturers = 0;
        int facilitators = 0;
        int examOfficers = 0;
        int coordinators = 0;
        for (StaffAssignment assignment : staffList) {
            switch (assignment.getKind()) {
                case LECTURER -> lecturers++;
                case FACILITATOR -> facilitators++;
                case EXAM_OFFICER -> examOfficers++;
                case COORDINATOR -> coordinators++;
            }
        }
        int copiedCount = 0;
        List<Skipped> skipped = List.of();
        if (copied != null) {
            copiedCount = copied.copied();
            skipped = copied.skipped();
        }
        return new StaffingCopy(copiedCount, lecturers, facilitators, examOfficers, coordinators, skipped);
    }

    private String gradingLabel(UUID sessionId) {
        GradingInForce inForce = grading.inForce(sessionId);
        int own = 0;
        for (ProgrammeRules programme : inForce.programmes()) {
            if (programme.ownRules()) {
                own++;
            }
        }
        String label = "Grading rules carry over: the default rules (version " + inForce.defaultRules().version() + ", coursework "
                + inForce.defaultRules().caWeight() + " / exam " + inForce.defaultRules().examWeight() + ")";
        if (own > 0) {
            label = label + "; " + CloseChecklist.plural(own, "programme keeps its", "programmes keep their") + " own rules";
        }
        return label + ".";
    }

    private String rolesLabel() {
        String label = "Heads of department, deans and other university roles are not tied to a session: they stay as they are.";
        Optional<com.odel.academic.dto.PeerDtos.StaffSummary> summary = identity.staffSummary();
        if (summary.isEmpty() || summary.get().byRole() == null) {
            return label;
        }
        int hods = summary.get().byRole().getOrDefault("HOD", 0L).intValue();
        int deans = summary.get().byRole().getOrDefault("DEAN", 0L).intValue();
        String people = CloseChecklist.plural(hods, "head of department", "heads of department") + " and " + CloseChecklist.plural(deans, "dean", "deans");
        return people + " stay as they are: university roles are not tied to a session.";
    }

    // ---------------------------------------------------------------- step 3: promotion preview

    /** The promotion: counts per programme and level and the exceptions (paged); after the start, the promotion applied. */
    public PromotionPreview promotion(UUID sessionId, int page, int size) {
        AcademicSession session = startedSession(sessionId);
        AcademicSession from = sessionOf(session.getStartedFromSessionId());
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNumber = Math.max(0, page);
        Optional<Promotion> applied = appliedPromotion(session.getId());
        if (applied.isPresent()) {
            AppliedView appliedView = appliedView(applied.get());
            return new PromotionPreview(named(session), named(from), appliedView.counts(), List.of(), List.of(), pageNumber, pageSize, 0,
                    appliedView, false, "The promotion is applied.");
        }
        String reason = secondSemesterOpen(from, semestersOf(from.getId()));
        Plan plan = plan(from);
        List<ExceptionRow> exceptions = exceptions(plan);
        int start = Math.min(exceptions.size(), pageNumber * pageSize);
        int end = Math.min(exceptions.size(), start + pageSize);
        return new PromotionPreview(
                named(session),
                named(from),
                counts(plan),
                byProgramme(plan),
                exceptions.subList(start, end),
                pageNumber,
                pageSize,
                exceptions.size(),
                null,
                reason == null,
                reason);
    }

    record Planned(StudentRef student, String programmeName, PromotionRules.Decision decision) {}

    record Plan(List<Planned> items) {}

    /** Every student's decision from the latest published semester of the session that ended (2nd, else 1st). */
    private Plan plan(AcademicSession from) {
        List<StudentRef> roster = students.roster();
        Map<UUID, Outcome> outcomes = new HashMap<>();
        List<Semester> fromSemesters = semestersOf(from.getId());
        for (Semester semester : fromSemesters) {
            for (Outcome outcome : results.closeData(semester.getId()).outcomes()) {
                outcomes.put(outcome.studentId(), outcome);
            }
        }
        Map<UUID, Programme> programmeById = new HashMap<>();
        for (Programme programme : tx.execute(status -> programmes.findAll())) {
            programmeById.put(programme.getId(), programme);
        }
        List<Planned> items = new ArrayList<>();
        for (StudentRef student : roster) {
            Programme programme = programmeById.get(student.programmeId());
            int finalLevel = finalLevel(programme);
            PromotionRules.Decision decision = PromotionRules.decide(student, outcomes.get(student.id()), finalLevel, from.getName());
            if (decision != null) {
                items.add(new Planned(student, student.programmeName(), decision));
            }
        }
        return new Plan(items);
    }

    static int finalLevel(Programme programme) {
        if (programme == null || programme.levels().isEmpty()) {
            return 0;
        }
        List<Integer> levels = programme.levels();
        return levels.get(levels.size() - 1);
    }

    static PromotionCounts counts(Plan plan) {
        int promoted = 0;
        int stayed = 0;
        int graduating = 0;
        for (Planned planned : plan.items()) {
            switch (planned.decision().kind()) {
                case PROMOTE -> promoted++;
                case STAY -> stayed++;
                case GRADUATE -> graduating++;
            }
        }
        return new PromotionCounts(plan.items().size(), promoted, stayed, graduating);
    }

    static List<LevelRow> byProgramme(Plan plan) {
        Map<String, int[]> counts = new TreeMap<>();
        Map<String, Planned> firstOfRow = new HashMap<>();
        for (Planned planned : plan.items()) {
            String key = planned.programmeName() + "|" + planned.decision().fromLevel();
            int[] row = counts.computeIfAbsent(key, ignored -> new int[3]);
            firstOfRow.putIfAbsent(key, planned);
            switch (planned.decision().kind()) {
                case PROMOTE -> row[0]++;
                case STAY -> row[1]++;
                case GRADUATE -> row[2]++;
            }
        }
        List<LevelRow> out = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : counts.entrySet()) {
            Planned first = firstOfRow.get(entry.getKey());
            int[] row = entry.getValue();
            int level = first.decision().fromLevel();
            out.add(new LevelRow(
                    first.student().programmeId(),
                    first.programmeName(),
                    level,
                    row[0] + row[1] + row[2],
                    row[0],
                    row[1],
                    row[2],
                    level + 100));
        }
        return out;
    }

    static List<ExceptionRow> exceptions(Plan plan) {
        List<ExceptionRow> out = new ArrayList<>();
        for (Planned planned : plan.items()) {
            PromotionRules.Decision decision = planned.decision();
            if (decision.kind() == PromotionRules.Kind.PROMOTE) {
                continue;
            }
            StudentRef student = planned.student();
            out.add(new ExceptionRow(
                    student.id(),
                    student.matricNumber(),
                    student.fullName(),
                    planned.programmeName(),
                    decision.fromLevel(),
                    decision.kind().name(),
                    decision.reason()));
        }
        out.sort(Comparator.comparing(ExceptionRow::outcome).thenComparing(ExceptionRow::matricNumber));
        return out;
    }

    // ---------------------------------------------------------------- step 4: start

    /**
     * Applies the promotion and makes the session active (the old one becomes ARCHIVED). A session already active with its promotion
     * applied answers already_started; one whose promotion was undone gets the promotion again.
     */
    public StartResult start(UUID sessionId, ConfirmIn in, AuditService.Actor actor) {
        AcademicSession session = startedSession(sessionId);
        AcademicSession from = sessionOf(session.getStartedFromSessionId());
        Optional<Promotion> applied = appliedPromotion(session.getId());
        if (applied.isPresent()) {
            String message = session.getName() + " has already started.";
            return new StartResult("already_started", sessionService.get(session.getId()), appliedView(applied.get()), message);
        }
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "confirm_needed", "Tick the box to confirm the promotion and the start of " + session.getName() + ".",
                    Map.of("confirm", "Tick the box to confirm."));
        }
        String reason = secondSemesterOpen(from, semestersOf(from.getId()));
        if (reason != null) {
            throw new ApiException(HttpStatus.CONFLICT, "second_semester_open", reason);
        }
        List<Semester> newSemesters = semestersOf(session.getId());
        if (!SessionService.complete(newSemesters)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "incomplete", "Add both semesters' dates and the registration window before starting " + session.getName() + ".");
        }
        Plan plan = plan(from);
        Promotion promotion = savePromotion(session, from, plan, actor);
        try {
            students.applyPromotions(new StudentsClient.PromotionIn(promotionItems(plan), "Promotion for " + session.getName(), actor.userId(), actor.name()));
        } catch (RuntimeException e) {
            tx.executeWithoutResult(status -> promotions.deleteById(promotion.getId()));
            throw e;
        }
        if (session.getStatus() != AcademicSession.Status.ACTIVE) {
            sessionService.activate(session.getId(), actor);
        }
        PromotionCounts counts = counts(plan);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "SESSION_STARTED", "session", session.getId(),
                actor.name() + " started " + session.getName() + ": " + counts.promoted() + " promoted, " + counts.stayed() + " kept at their level, "
                        + counts.graduating() + " graduated", null, counts));
        tellStudents(plan, session, newSemesters);
        String message = session.getName() + " has started. The promotion can be undone until " + day(promotion.getUndoUntil()) + ".";
        return new StartResult("started", sessionService.get(session.getId()), appliedView(promotion), message);
    }

    private Promotion savePromotion(AcademicSession session, AcademicSession from, Plan plan, AuditService.Actor actor) {
        Instant now = clock.instant();
        Promotion promotion = new Promotion();
        promotion.setId(UUID.randomUUID());
        promotion.setSessionId(session.getId());
        promotion.setFromSessionId(from.getId());
        promotion.setStatus(Promotion.Status.APPLIED);
        promotion.setAppliedAt(now);
        promotion.setAppliedBy(actor.userId());
        promotion.setAppliedByName(actor.name());
        promotion.setUndoUntil(now.plus(UNDO_WINDOW));
        promotion.setCounts(toJson(counts(plan)));
        promotion.setChanges(toJson(changes(plan)));
        tx.executeWithoutResult(status -> promotions.save(promotion));
        return promotion;
    }

    /** Only the students whose level or status changes. */
    static List<Change> changes(Plan plan) {
        List<Change> out = new ArrayList<>();
        for (Planned planned : plan.items()) {
            PromotionRules.Decision decision = planned.decision();
            if (!decision.changes()) {
                continue;
            }
            out.add(new Change(planned.student().id(), decision.fromLevel(), decision.toLevel(), decision.fromStatus(), decision.toStatus()));
        }
        return out;
    }

    private static List<StudentsClient.PromotionItem> promotionItems(Plan plan) {
        List<StudentsClient.PromotionItem> items = new ArrayList<>();
        for (Change change : changes(plan)) {
            items.add(new StudentsClient.PromotionItem(change.studentId(), change.toLevel(), change.toStatus()));
        }
        return items;
    }

    private void tellStudents(Plan plan, AcademicSession session, List<Semester> newSemesters) {
        String nextStep = "We will tell you when registration opens.";
        for (Semester semester : newSemesters) {
            if (semester.getNumber() == 1 && semester.getRegOpensOn() != null) {
                nextStep = "Registration for the 1st semester opens on " + SessionDates.DAY.format(semester.getRegOpensOn()) + ".";
            }
        }
        List<CloseNotifier.SessionNews> news = new ArrayList<>();
        for (Planned planned : plan.items()) {
            if (!"ACTIVE".equals(planned.student().status()) && !"GRADUATED".equals(planned.decision().toStatus())) {
                continue;
            }
            news.add(newsFor(planned, session.getName(), nextStep));
        }
        notifier.sessionStarted(news);
    }

    static CloseNotifier.SessionNews newsFor(Planned planned, String sessionName, String nextStep) {
        PromotionRules.Decision decision = planned.decision();
        Map<String, Object> vars = new HashMap<>();
        vars.put("sessionName", sessionName);
        vars.put("nextStep", nextStep);
        if (decision.kind() == PromotionRules.Kind.GRADUATE) {
            vars.put("programme", planned.programmeName());
            String degreeClass = "";
            if (decision.reason() != null && decision.reason().contains(" · ")) {
                degreeClass = " (" + decision.reason().substring(decision.reason().indexOf(" · ") + 3) + ")";
            }
            vars.put("degreeClass", degreeClass);
            return new CloseNotifier.SessionNews(planned.student(), "session.graduated", vars);
        }
        if (decision.kind() == PromotionRules.Kind.PROMOTE) {
            vars.put("outcome", "You are now in " + decision.toLevel() + "L.");
        } else {
            vars.put("outcome", decision.reason() + ". Your study centre can tell you what comes next.");
        }
        return new CloseNotifier.SessionNews(planned.student(), "session.started", vars);
    }

    // ---------------------------------------------------------------- undo

    /** Puts every student back as before the promotion, within 24 hours of it. The session stays active; start applies it again. */
    public AppliedView undo(UUID promotionId, ConfirmIn in, AuditService.Actor actor) {
        Promotion promotion = tx.execute(status -> promotions.findById(promotionId).orElseThrow(ApiException::notFound));
        if (promotion.getStatus() == Promotion.Status.UNDONE) {
            throw new ApiException(HttpStatus.CONFLICT, "already_undone", "This promotion was already undone on " + day(promotion.getUndoneAt()) + ".");
        }
        Instant now = clock.instant();
        if (now.isAfter(promotion.getUndoUntil())) {
            throw new ApiException(HttpStatus.CONFLICT, "undo_expired", "A promotion can only be undone within 24 hours, and this one was applied on "
                    + day(promotion.getAppliedAt()) + ". Change individual students' levels in Students instead.");
        }
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "confirm_needed", "Tick the box to confirm you want to undo the promotion.",
                    Map.of("confirm", "Tick the box to confirm."));
        }
        List<StudentsClient.PromotionItem> back = new ArrayList<>();
        for (Change change : changesOf(promotion)) {
            back.add(new StudentsClient.PromotionItem(change.studentId(), change.fromLevel(), change.fromStatus()));
        }
        students.applyPromotions(new StudentsClient.PromotionIn(back, "Promotion undone", actor.userId(), actor.name()));
        Promotion undone = tx.execute(status -> {
            Promotion fresh = promotions.findById(promotionId).orElseThrow();
            fresh.setStatus(Promotion.Status.UNDONE);
            fresh.setUndoneAt(now);
            fresh.setUndoneByName(actor.name());
            return promotions.save(fresh);
        });
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "PROMOTION_UNDONE", "promotion", promotionId,
                actor.name() + " undid the promotion of " + back.size() + " students", null, Map.of("students", back.size())));
        return appliedView(undone);
    }

    // ---------------------------------------------------------------- helpers

    private AcademicSession activeSession() {
        return tx.execute(status -> sessions.findFirstByStatus(AcademicSession.Status.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "no_session", "There is no active session to start from.")));
    }

    private AcademicSession sessionOf(UUID id) {
        return tx.execute(status -> sessions.findById(id).orElseThrow(ApiException::notFound));
    }

    /** A session created by step 1 (it knows the session it was started from); 409 for any other. */
    private AcademicSession startedSession(UUID sessionId) {
        AcademicSession session = sessionOf(sessionId);
        if (session.getStartedFromSessionId() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "not_next_session", session.getName() + " was not started from another session. Use Start the next session.");
        }
        return session;
    }

    private List<Semester> semestersOf(UUID sessionId) {
        return tx.execute(status -> semesters.findBySessionIdOrderByNumber(sessionId));
    }

    private Optional<Promotion> appliedPromotion(UUID sessionId) {
        List<Promotion> list = tx.execute(status -> promotions.forSession(sessionId));
        for (Promotion promotion : list) {
            if (promotion.getStatus() == Promotion.Status.APPLIED) {
                return Optional.of(promotion);
            }
        }
        return Optional.empty();
    }

    /** Null when the next session can start; else why not (the 2nd semester is still open). */
    static String secondSemesterOpen(AcademicSession session, List<Semester> sessionSemesters) {
        for (Semester semester : sessionSemesters) {
            if (semester.getNumber() == 2 && !semester.closed()) {
                return "Close the 2nd semester of " + session.getName() + " before starting the next session.";
            }
        }
        return null;
    }

    /** "2026/2027" → "2027/2028". */
    static String nextName(String name) {
        if (name == null || !name.matches(SessionDates.NAME)) {
            return null;
        }
        String[] years = name.split("/");
        int first = Integer.parseInt(years[0]) + 1;
        return first + "/" + (first + 1);
    }

    /** The active session's dates one year on (a suggestion for the empty form). */
    static List<SemesterIn> suggestedSemesters(List<Semester> activeSemesters) {
        List<SemesterIn> out = new ArrayList<>();
        for (Semester semester : activeSemesters) {
            Registration registration = null;
            if (semester.getRegOpensOn() != null) {
                registration = new Registration(
                        yearOn(semester.getRegOpensOn()),
                        yearOn(semester.getRegClosesOn()),
                        yearOn(semester.getLateRegClosesOn()));
            }
            out.add(new SemesterIn(semester.getNumber(), yearOn(semester.getStartsOn()), yearOn(semester.getEndsOn()), registration));
        }
        return out;
    }

    private static LocalDate yearOn(LocalDate date) {
        if (date == null) {
            return null;
        }
        return date.plusYears(1);
    }

    /** The active session's last semester's fee: the default for the new 1st semester. */
    private FeeView lastFee(List<Semester> activeSemesters) {
        if (activeSemesters.isEmpty()) {
            return null;
        }
        Semester last = activeSemesters.get(activeSemesters.size() - 1);
        try {
            SemesterFee fee = payments.fee(last.getId());
            return new FeeView(fee.amount(), fee.amountLabel());
        } catch (RuntimeException e) {
            log.warn("Semester fee unavailable: {}", e.getMessage());
            return null;
        }
    }

    private AppliedView appliedView(Promotion promotion) {
        boolean canUndo = promotion.getStatus() == Promotion.Status.APPLIED && !clock.instant().isAfter(promotion.getUndoUntil());
        return new AppliedView(
                promotion.getId(),
                promotion.getStatus().name(),
                promotion.getAppliedAt(),
                promotion.getAppliedByName(),
                promotion.getUndoUntil(),
                canUndo,
                promotion.getUndoneAt(),
                promotion.getUndoneByName(),
                fromJson(promotion.getCounts(), new TypeReference<PromotionCounts>() {}));
    }

    private List<Change> changesOf(Promotion promotion) {
        return fromJson(promotion.getChanges(), new TypeReference<List<Change>>() {});
    }

    private CopyResult copyResult(String text) {
        if (text == null) {
            return null;
        }
        return fromJson(text, new TypeReference<CopyResult>() {});
    }

    private static Named named(AcademicSession session) {
        return new Named(session.getId(), session.getName());
    }

    private static String day(Instant at) {
        return SemesterCloseService.day(at);
    }

    private String toJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T fromJson(String text, TypeReference<T> type) {
        try {
            return json.readValue(text, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
