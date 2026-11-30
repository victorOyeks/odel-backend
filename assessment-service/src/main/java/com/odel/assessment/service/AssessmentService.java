package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.AssessmentDtos.*;
import com.odel.assessment.dto.BankDtos.QuestionView;
import com.odel.assessment.dto.PeerDtos.CentreFacilitator;
import com.odel.assessment.dto.PeerDtos.CourseStudent;
import com.odel.assessment.entity.*;
import com.odel.assessment.repository.*;
import com.odel.assessment.service.CourseAccess.CourseSeat;
import com.odel.assessment.service.CourseAccess.Term;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/**
 * Quizzes and assignments for staff (AB-01 … AB-05c): the course's list, create, edit, questions, brief, rubric, publish, close
 * early, delete a draft, duplicate. Only the course's lecturer changes anything; facilitators, the HOD and the ODeL office read.
 */
@Service
public class AssessmentService {
    static final Set<String> FILE_TYPES = Set.of("pdf", "docx", "txt", "jpg", "png");
    private static final Duration LINK = Duration.ofMinutes(15);
    private final AssessmentRepository assessments;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionRepository questions;
    private final RubricCriterionRepository criteria;
    private final RubricLevelRepository levels;
    private final AttemptRepository attempts;
    private final SubmissionRepository submissions;
    private final CourseAccess access;
    private final PeerClient peers;
    private final StorageService storage;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AssessmentService(AssessmentRepository assessments, QuizQuestionRepository quizQuestions, QuestionRepository questions,
                             RubricCriterionRepository criteria, RubricLevelRepository levels, AttemptRepository attempts,
                             SubmissionRepository submissions, CourseAccess access, PeerClient peers, StorageService storage, Notifier notifier,
                             AuditService audit, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.quizQuestions = quizQuestions;
        this.questions = questions;
        this.criteria = criteria;
        this.levels = levels;
        this.attempts = attempts;
        this.submissions = submissions;
        this.access = access;
        this.peers = peers;
        this.storage = storage;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ courses (AB-01)

    /** The caller's courses this semester with how much waits to be marked. */
    public CourseList courses(CurrentUser cu) {
        Term term = access.currentTerm();
        List<CourseSeat> seats = access.myCourses(cu);
        List<UUID> courseIds = new ArrayList<>();
        for (CourseSeat seat : seats) {
            courseIds.add(seat.courseId());
        }
        Map<UUID, List<Assessment>> byCourse = new HashMap<>();
        List<UUID> assessmentIds = new ArrayList<>();
        if (!courseIds.isEmpty()) {
            for (Assessment assessment : assessments.forCourses(courseIds, term.semesterId())) {
                byCourse.computeIfAbsent(assessment.getCourseId(), id -> new ArrayList<>()).add(assessment);
                assessmentIds.add(assessment.getId());
            }
        }
        Map<UUID, Counts.SubmissionCounts> submitted = submissionCounts(assessmentIds);
        Map<UUID, Counts.AttemptCounts> attempted = attemptCounts(assessmentIds);
        List<CourseItem> items = new ArrayList<>();
        for (CourseSeat seat : seats) {
            items.add(courseItem(seat, byCourse.getOrDefault(seat.courseId(), List.of()), submitted, attempted));
        }
        return new CourseList(new SemesterRef(term.semesterId(), term.label()), items);
    }

    private static CourseItem courseItem(CourseSeat seat, List<Assessment> list, Map<UUID, Counts.SubmissionCounts> submitted,
                                         Map<UUID, Counts.AttemptCounts> attempted) {
        long toMark = 0;
        long onHold = 0;
        for (Assessment assessment : list) {
            Counts.SubmissionCounts submissionCounts = submitted.get(assessment.getId());
            if (submissionCounts != null) {
                toMark += submissionCounts.toMark();
                onHold += submissionCounts.onHold();
            }
            Counts.AttemptCounts attemptCounts = attempted.get(assessment.getId());
            if (attemptCounts != null) {
                toMark += attemptCounts.toMark();
            }
        }
        return new CourseItem(seat.courseId(), seat.code(), seat.title(), seat.seat().name(), list.size(), (int) toMark, (int) onHold);
    }

    /** AB-01: one course's assessments with progress, the weights and what is on hold. */
    public CourseView course(CurrentUser cu, UUID courseId) {
        CourseSeat seat = access.seat(cu, courseId);
        Term term = access.currentTerm();
        int caTotal = access.caTotal(courseId, term.sessionId());
        int classSize = peers.classList(courseId, term.semesterId()).size();
        List<Assessment> list = assessments.forCourse(courseId, term.semesterId());
        List<UUID> ids = new ArrayList<>();
        for (Assessment assessment : list) {
            ids.add(assessment.getId());
        }
        Map<UUID, Counts.SubmissionCounts> submitted = submissionCounts(ids);
        Map<UUID, Counts.AttemptCounts> attempted = attemptCounts(ids);
        Instant now = clock.instant();
        List<AssessmentItem> items = new ArrayList<>();
        BigDecimal weightsTotal = BigDecimal.ZERO;
        int onHold = 0;
        for (Assessment assessment : list) {
            if (assessment.getWeight() != null) {
                weightsTotal = weightsTotal.add(assessment.getWeight());
            }
            Counts.SubmissionCounts submissionCounts = submitted.get(assessment.getId());
            if (submissionCounts != null) {
                onHold += (int) submissionCounts.onHold();
            }
            String progress = progress(assessment, classSize, submissionCounts, attempted.get(assessment.getId()));
            items.add(item(assessment, now, progress));
        }
        boolean weightsOk = weightsTotal.compareTo(BigDecimal.valueOf(caTotal)) == 0;
        return new CourseView(new CourseRef(seat.courseId(), seat.code(), seat.title()), new SemesterRef(term.semesterId(), term.label()),
                seat.seat().name(), caTotal, weightsTotal, weightsOk, onHold, items);
    }

    static String progress(Assessment assessment, int classSize, Counts.SubmissionCounts submitted, Counts.AttemptCounts attempted) {
        if (assessment.isDraft()) {
            return "Draft";
        }
        if (assessment.isQuiz()) {
            long students = attempted == null ? 0 : attempted.students();
            long toMark = attempted == null ? 0 : attempted.toMark();
            String line = students + " of " + classSize + " attempted";
            if (toMark > 0) {
                line = line + " · " + Labels.plural(toMark, "short answer", "short answers") + " to mark";
            }
            return line;
        }
        if (submitted == null) {
            return "0 of " + classSize + " submitted";
        }
        long marked = submitted.submitted() - submitted.toMark();
        String line = submitted.submitted() + " submitted · " + marked + " marked";
        if (submitted.onHold() > 0) {
            line = line + " · " + submitted.onHold() + " on hold";
        }
        return line;
    }

    private AssessmentItem item(Assessment assessment, Instant now, String progress) {
        return new AssessmentItem(
                assessment.getId(),
                assessment.getKind().name(),
                assessment.getTitle(),
                state(assessment, now),
                stateLabel(assessment, now),
                assessment.getOpensAt(),
                assessment.getClosesAt(),
                Labels.at(assessment.getClosesAt()),
                assessment.getWeight(),
                assessment.getTotalMarks(),
                progress
        );
    }

    /** DRAFT, SCHEDULED (published, opens later), OPEN, or CLOSED (past its close or due time, or closed early). */
    public static String state(Assessment assessment, Instant now) {
        if (assessment.isDraft()) {
            return "DRAFT";
        }
        if (assessment.getStatus() == Assessment.Status.CLOSED) {
            return "CLOSED";
        }
        if (now.isBefore(assessment.getOpensAt())) {
            return "SCHEDULED";
        }
        if (now.isBefore(assessment.getClosesAt())) {
            return "OPEN";
        }
        if (takesLateWorkAt(assessment, now)) {
            return "OPEN";
        }
        return "CLOSED";
    }

    static boolean takesLateWorkAt(Assessment assessment, Instant now) {
        if (assessment.isQuiz() || !"ACCEPT".equals(assessment.getLateRule()) || assessment.getLateClosesAt() == null) {
            return false;
        }
        return now.isBefore(assessment.getLateClosesAt());
    }

    static String stateLabel(Assessment assessment, Instant now) {
        String state = state(assessment, now);
        if (state.equals("DRAFT")) {
            return "Draft";
        }
        if (state.equals("SCHEDULED")) {
            return "Opens " + Labels.at(assessment.getOpensAt());
        }
        if (state.equals("CLOSED")) {
            return "Closed";
        }
        if (!now.isBefore(assessment.getClosesAt())) {
            return "Past due · late work until " + Labels.at(assessment.getLateClosesAt());
        }
        if (assessment.isQuiz()) {
            return "Open · closes " + Labels.at(assessment.getClosesAt());
        }
        return "Open · due " + Labels.at(assessment.getClosesAt());
    }

    private Map<UUID, Counts.SubmissionCounts> submissionCounts(List<UUID> assessmentIds) {
        Map<UUID, Counts.SubmissionCounts> out = new HashMap<>();
        if (assessmentIds.isEmpty()) {
            return out;
        }
        for (Counts.SubmissionCounts counts : submissions.countsFor(assessmentIds)) {
            out.put(counts.assessmentId(), counts);
        }
        return out;
    }

    private Map<UUID, Counts.AttemptCounts> attemptCounts(List<UUID> assessmentIds) {
        Map<UUID, Counts.AttemptCounts> out = new HashMap<>();
        if (assessmentIds.isEmpty()) {
            return out;
        }
        for (Counts.AttemptCounts counts : attempts.countsFor(assessmentIds)) {
            out.put(counts.assessmentId(), counts);
        }
        return out;
    }

    // ------------------------------------------------------------------ create and edit (AB-02, AB-05)

    /** A new draft quiz (lecturer). */
    public AssessmentView createQuiz(CurrentUser cu, UUID courseId, AssessmentIn in) {
        return create(cu, courseId, in, Assessment.Kind.QUIZ);
    }

    /** A new draft assignment with its rubric (lecturer). */
    public AssessmentView createAssignment(CurrentUser cu, UUID courseId, AssessmentIn in) {
        return create(cu, courseId, in, Assessment.Kind.ASSIGNMENT);
    }

    private AssessmentView create(CurrentUser cu, UUID courseId, AssessmentIn in, Assessment.Kind kind) {
        CourseSeat seat = access.seat(cu, courseId);
        CourseAccess.requireLecturer(seat);
        Term term = access.currentTerm();
        String actorName = access.actor(cu).name();
        Assessment saved = tx.execute(status -> {
            Assessment assessment = new Assessment();
            assessment.setId(UUID.randomUUID());
            assessment.setKind(kind);
            assessment.setCourseId(seat.courseId());
            assessment.setCourseCode(seat.code());
            assessment.setCourseTitle(seat.title());
            assessment.setSemesterId(term.semesterId());
            assessment.setSessionId(term.sessionId());
            assessment.setSessionName(term.sessionName());
            assessment.setStatus(Assessment.Status.DRAFT);
            assessment.setTotalMarks(BigDecimal.ZERO);
            assessment.setCreatedById(cu.userId());
            assessment.setCreatedByName(actorName);
            assessment.setCreatedAt(clock.instant());
            applySettings(assessment, in);
            assessments.save(assessment);
            if (kind == Assessment.Kind.ASSIGNMENT) {
                saveRubric(assessment, in.rubric());
            }
            return assessment;
        });
        return view(cu, saved, seat);
    }

    /** Settings, checked field by field. A published assessment keeps its kind-specific limits once students have started. */
    void applySettings(Assessment assessment, AssessmentIn in) {
        if (in == null) {
            throw ApiException.badRequest("invalid", "Fill in the settings.");
        }
        Map<String, String> problems = new LinkedHashMap<>();
        String title = in.title() == null ? "" : in.title().trim();
        if (title.isEmpty() || title.length() > 200) {
            problems.put("title", "Give it a title (up to 200 characters).");
        }
        if (in.opensAt() == null) {
            problems.put("opensAt", "Choose when it opens.");
        }
        if (in.closesAt() == null) {
            problems.put("closesAt", "Choose when it closes (an assignment's due date).");
        }
        if (in.opensAt() != null && in.closesAt() != null && !in.closesAt().isAfter(in.opensAt())) {
            problems.put("closesAt", "It must close (or be due) after it opens.");
        }
        if (assessment.isQuiz()) {
            checkQuizSettings(in, problems);
        } else {
            checkAssignmentSettings(in, problems);
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        assessment.setTitle(title);
        assessment.setInstructions(in.instructions() == null ? null : in.instructions().trim());
        assessment.setOpensAt(in.opensAt());
        assessment.setClosesAt(in.closesAt());
        if (assessment.isQuiz()) {
            copyQuizSettings(assessment, in);
        } else {
            copyAssignmentSettings(assessment, in);
        }
        assessment.setUpdatedAt(clock.instant());
    }

    private static void checkQuizSettings(AssessmentIn in, Map<String, String> problems) {
        if (in.timeLimitMinutes() != null && (in.timeLimitMinutes() < 1 || in.timeLimitMinutes() > 600)) {
            problems.put("timeLimitMinutes", "A time limit is 1 to 600 minutes, or none.");
        }
        int attemptLimit = in.attemptLimit() == null ? 1 : in.attemptLimit();
        if (attemptLimit < 1 || attemptLimit > 10) {
            problems.put("attemptLimit", "Allow 1 to 10 attempts.");
        }
        String showResults = in.showResults() == null ? "AFTER_SUBMIT" : in.showResults();
        if (!showResults.equals("AFTER_SUBMIT") && !showResults.equals("AFTER_CLOSE")) {
            problems.put("showResults", "Show results after each attempt or after the quiz closes.");
        }
    }

    private static void copyQuizSettings(Assessment assessment, AssessmentIn in) {
        assessment.setTimeLimitMinutes(in.timeLimitMinutes());
        assessment.setAttemptLimit(in.attemptLimit() == null ? 1 : in.attemptLimit());
        assessment.setShowResults(in.showResults() == null ? "AFTER_SUBMIT" : in.showResults());
    }

    private static void checkAssignmentSettings(AssessmentIn in, Map<String, String> problems) {
        String lateRule = in.lateRule() == null ? "ACCEPT" : in.lateRule();
        if (!lateRule.equals("ACCEPT") && !lateRule.equals("CLOSED")) {
            problems.put("lateRule", "Choose whether late work is accepted.");
        }
        int penalty = in.latePenaltyPercent() == null ? 0 : in.latePenaltyPercent();
        if (penalty < 0 || penalty > 100) {
            problems.put("latePenaltyPercent", "A late penalty is 0 to 100 percent of the marks.");
        }
        if (in.lateClosesAt() != null && in.closesAt() != null && !in.lateClosesAt().isAfter(in.closesAt())) {
            problems.put("lateClosesAt", "Late work must be accepted until after the due date.");
        }
        int maxFileMb = in.maxFileMb() == null ? 20 : in.maxFileMb();
        if (maxFileMb < 1 || maxFileMb > 50) {
            problems.put("maxFileMb", "The file size limit is 1 to 50 MB.");
        }
        if (in.allowedTypes() != null) {
            for (String type : in.allowedTypes()) {
                if (type == null || !FILE_TYPES.contains(type.trim().toLowerCase(Locale.ROOT))) {
                    problems.put("allowedTypes", "Allowed file types are PDF, DOCX, TXT, JPG and PNG.");
                }
            }
        }
        checkRubric(in.rubric(), problems);
    }

    private static void checkRubric(List<CriterionIn> rubric, Map<String, String> problems) {
        if (rubric == null) {
            return;
        }
        for (CriterionIn criterion : rubric) {
            if (criterion == null || criterion.title() == null || criterion.title().isBlank()) {
                problems.put("rubric", "Give every rubric line a name.");
                return;
            }
            if (criterion.levels() == null || criterion.levels().isEmpty()) {
                problems.put("rubric", "Give \"" + criterion.title().trim() + "\" at least one level with its marks.");
                return;
            }
            for (LevelIn level : criterion.levels()) {
                boolean bad = level == null || level.label() == null || level.label().isBlank() || level.marks() == null
                        || level.marks().signum() < 0 || level.marks().compareTo(BigDecimal.valueOf(100)) > 0;
                if (bad) {
                    problems.put("rubric", "Each level of \"" + criterion.title().trim() + "\" needs a name and 0 to 100 marks.");
                    return;
                }
            }
        }
    }

    private void copyAssignmentSettings(Assessment assessment, AssessmentIn in) {
        assessment.setLateRule(in.lateRule() == null ? "ACCEPT" : in.lateRule());
        assessment.setLatePenaltyPercent(in.latePenaltyPercent() == null ? 0 : in.latePenaltyPercent());
        Instant lateClosesAt = in.lateClosesAt();
        if (lateClosesAt == null && "ACCEPT".equals(assessment.getLateRule())) {
            lateClosesAt = in.closesAt().plus(Duration.ofDays(7));
        }
        if ("CLOSED".equals(assessment.getLateRule())) {
            lateClosesAt = null;
        }
        assessment.setLateClosesAt(lateClosesAt);
        assessment.setMaxFileMb(in.maxFileMb() == null ? 20 : in.maxFileMb());
        List<String> types = in.allowedTypes();
        if (types == null || types.isEmpty()) {
            types = List.of("pdf", "docx", "txt");
        }
        List<String> cleaned = new ArrayList<>();
        for (String type : types) {
            cleaned.add(type.trim().toLowerCase(Locale.ROOT));
        }
        assessment.setAllowedTypes(String.join(",", cleaned));
        LocalDate markingDue = in.markingDueOn();
        if (markingDue == null) {
            markingDue = in.closesAt().atZone(Labels.LAGOS).toLocalDate().plusDays(7);
        }
        assessment.setMarkingDueOn(markingDue);
    }

    /** Replaces the rubric; the assignment's total is the sum of each line's highest level. */
    private void saveRubric(Assessment assessment, List<CriterionIn> rubric) {
        levels.deleteForAssessment(assessment.getId());
        criteria.deleteForAssessment(assessment.getId());
        levels.flush();
        criteria.flush();
        BigDecimal total = BigDecimal.ZERO;
        List<RubricLevel> newLevels = new ArrayList<>();
        int position = 0;
        for (CriterionIn in : rubric == null ? List.<CriterionIn>of() : rubric) {
            RubricCriterion criterion = new RubricCriterion();
            criterion.setId(UUID.randomUUID());
            criterion.setAssessmentId(assessment.getId());
            criterion.setPosition(position);
            criterion.setTitle(in.title().trim());
            BigDecimal max = BigDecimal.ZERO;
            int levelPosition = 0;
            for (LevelIn levelIn : in.levels()) {
                newLevels.add(level(assessment, criterion, levelIn, levelPosition));
                if (levelIn.marks().compareTo(max) > 0) {
                    max = levelIn.marks();
                }
                levelPosition++;
            }
            criterion.setMaxMarks(max);
            criteria.save(criterion);
            total = total.add(max);
            position++;
        }
        criteria.flush();
        levels.saveAll(newLevels);
        assessment.setTotalMarks(total);
        assessments.save(assessment);
    }

    private static RubricLevel level(Assessment assessment, RubricCriterion criterion, LevelIn in, int position) {
        RubricLevel level = new RubricLevel();
        level.setId(UUID.randomUUID());
        level.setAssessmentId(assessment.getId());
        level.setCriterionId(criterion.getId());
        level.setPosition(position);
        level.setLabel(in.label().trim());
        level.setMarks(in.marks());
        return level;
    }

    /** The staff view of one quiz or assignment. */
    public AssessmentView get(CurrentUser cu, UUID id) {
        Assessment assessment = find(id);
        CourseSeat seat = access.seat(cu, assessment.getCourseId());
        return view(cu, assessment, seat);
    }

    /**
     * Edit (AB-01d "Edit settings", AB-02b). A draft changes freely; once published the times, title, instructions and late rule may
     * change, but a quiz's limits are fixed once a student has started, and the rubric once work is marked.
     */
    public AssessmentView update(CurrentUser cu, UUID id, AssessmentIn in) {
        Assessment assessment = find(id);
        CourseSeat seat = access.seat(cu, assessment.getCourseId());
        CourseAccess.requireLecturer(seat);
        tx.executeWithoutResult(status -> {
            Assessment fresh = find(id);
            if (!fresh.isDraft() && fresh.isQuiz() && attempts.anyStarted(id) && quizLimitsChange(fresh, in)) {
                throw new ApiException(HttpStatus.CONFLICT, "started",
                        "Students have started " + fresh.getTitle() + ": its time and attempt limits cannot change now.");
            }
            applySettings(fresh, in);
            assessments.save(fresh);
            boolean rubricGiven = in.rubric() != null && !in.rubric().isEmpty();
            if (!fresh.isQuiz() && rubricGiven && noneMarked(fresh)) {
                saveRubric(fresh, in.rubric());
            }
        });
        return view(cu, find(id), seat);
    }

    private static boolean quizLimitsChange(Assessment quiz, AssessmentIn in) {
        boolean sameTime = Objects.equals(quiz.getTimeLimitMinutes(), in.timeLimitMinutes());
        int attemptLimit = in.attemptLimit() == null ? 1 : in.attemptLimit();
        boolean sameAttempts = quiz.getAttemptLimit() != null && quiz.getAttemptLimit() == attemptLimit;
        return !sameTime || !sameAttempts;
    }

    private boolean noneMarked(Assessment assignment) {
        for (Submission submission : submissions.forAssessment(assignment.getId())) {
            if (submission.getStatus() != Submission.Status.SUBMITTED) {
                return false;
            }
        }
        return true;
    }

    /** Sets a draft quiz's questions in order (AB-03 reorder, AB-03h add from the bank, AB-03g remove). */
    public AssessmentView setQuestions(CurrentUser cu, UUID id, QuestionIds in) {
        Assessment quiz = find(id);
        CourseSeat seat = access.seat(cu, quiz.getCourseId());
        CourseAccess.requireLecturer(seat);
        if (!quiz.isQuiz()) {
            throw ApiException.notFound();
        }
        if (!quiz.isDraft()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_draft", quiz.getTitle() + " is published: its questions are fixed.");
        }
        List<UUID> ids = in == null || in.questionIds() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(in.questionIds()));
        tx.executeWithoutResult(status -> placeQuestions(quiz, ids));
        return view(cu, find(id), seat);
    }

    private void placeQuestions(Assessment quiz, List<UUID> ids) {
        Map<UUID, Question> found = new HashMap<>();
        for (Question question : questions.findAllInTenant(ids)) {
            found.put(question.getId(), question);
        }
        BigDecimal total = BigDecimal.ZERO;
        quizQuestions.deleteForQuiz(quiz.getId());
        quizQuestions.flush();
        List<QuizQuestion> placed = new ArrayList<>();
        int position = 0;
        for (UUID questionId : ids) {
            Question question = found.get(questionId);
            if (question == null || !question.getCourseId().equals(quiz.getCourseId())) {
                throw ApiException.badRequest("invalid", "Choose questions from the " + quiz.getCourseCode() + " bank.");
            }
            QuizQuestion quizQuestion = new QuizQuestion();
            quizQuestion.setId(UUID.randomUUID());
            quizQuestion.setAssessmentId(quiz.getId());
            quizQuestion.setQuestionId(questionId);
            quizQuestion.setPosition(position);
            placed.add(quizQuestion);
            total = total.add(question.getMarks());
            position++;
        }
        quizQuestions.saveAll(placed);
        quiz.setTotalMarks(total);
        quiz.setUpdatedAt(clock.instant());
        assessments.save(quiz);
    }

    // ------------------------------------------------------------------ brief file

    /** A link to upload the brief or marking guide (PDF, 20 MB) straight to storage. */
    public UploadLink briefUploadLink(CurrentUser cu, UUID id, FileIn in) {
        Assessment assignment = find(id);
        CourseAccess.requireLecturer(access.seat(cu, assignment.getCourseId()));
        if (in == null || in.fileName() == null || !TextExtractor.extension(in.fileName()).equals("pdf")) {
            throw ApiException.badRequest("wrong_type", "Upload the brief as a PDF.");
        }
        if (in.size() != null && in.size() > 20L * 1024 * 1024) {
            throw ApiException.badRequest("file_too_large", "The brief is larger than 20 MB. Save it smaller and try again.");
        }
        String key = "assessments/" + TenantContext.require() + "/" + id + "/brief-" + UUID.randomUUID() + ".pdf";
        String url = storage.presignPut(key, LINK);
        return new UploadLink(key, url, "PUT", Map.of("Content-Type", "application/pdf"), clock.instant().plus(LINK));
    }

    /** Attaches the uploaded brief. */
    public AssessmentView setBrief(CurrentUser cu, UUID id, FileIn in) {
        Assessment assignment = find(id);
        CourseSeat seat = access.seat(cu, assignment.getCourseId());
        CourseAccess.requireLecturer(seat);
        String prefix = "assessments/" + TenantContext.require() + "/" + id + "/brief-";
        if (in == null || in.key() == null || !in.key().startsWith(prefix) || in.key().contains("..")) {
            throw ApiException.badRequest("invalid", "Upload the brief again.");
        }
        if (storage.size(in.key()).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "upload_missing", "We could not find the uploaded file. Upload it again.");
        }
        tx.executeWithoutResult(status -> {
            Assessment fresh = find(id);
            fresh.setBriefKey(in.key());
            fresh.setBriefFileName(in.fileName() == null ? "brief.pdf" : in.fileName());
            fresh.setUpdatedAt(clock.instant());
            assessments.save(fresh);
        });
        return view(cu, find(id), seat);
    }

    // ------------------------------------------------------------------ publish, close, delete, duplicate

    /** AB-04 / AB-05b: checks, publishes and tells the class. */
    public AssessmentView publish(CurrentUser cu, UUID id) {
        Assessment assessment = find(id);
        CourseSeat seat = access.seat(cu, assessment.getCourseId());
        CourseAccess.requireLecturer(seat);
        if (!assessment.isDraft()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_draft", assessment.getTitle() + " is already published.");
        }
        List<String> problems = publishProblems(assessment);
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "cannot_publish", "Fix these first: " + problems.get(0), null, Map.of("problems", problems));
        }
        List<CourseStudent> students = peers.classList(assessment.getCourseId(), assessment.getSemesterId());
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            Assessment fresh = find(id);
            fresh.setStatus(Assessment.Status.PUBLISHED);
            fresh.setPublishedAt(clock.instant());
            fresh.setUpdatedAt(clock.instant());
            assessments.save(fresh);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_PUBLISHED", "assessment", fresh.getId(),
                    actor.name() + " published " + fresh.getCourseCode() + " " + fresh.getTitle(), null, Map.of("opensAt", fresh.getOpensAt().toString())));
        });
        tellClass(find(id), students);
        return view(cu, find(id), seat);
    }

    /** What stops an assessment being published (AB-04b), in plain words. */
    List<String> publishProblems(Assessment assessment) {
        List<String> problems = new ArrayList<>();
        if (!assessment.getClosesAt().isAfter(clock.instant())) {
            problems.add("The close or due date has passed: choose a later one.");
        }
        if (assessment.isQuiz()) {
            if (quizQuestions.forQuiz(assessment.getId()).isEmpty()) {
                problems.add("Add at least one question.");
            }
            return problems;
        }
        if (criteria.forAssessment(assessment.getId()).isEmpty() || assessment.getTotalMarks().signum() == 0) {
            problems.add("Add a rubric with marks: it gives the assignment its total.");
        }
        return problems;
    }

    private void tellClass(Assessment assessment, List<CourseStudent> students) {
        List<Notifier.ToStudent> messages = new ArrayList<>();
        for (CourseStudent student : students) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("courseCode", assessment.getCourseCode());
            vars.put("title", assessment.getTitle());
            vars.put("kind", kindWord(assessment));
            vars.put("opens", Labels.at(assessment.getOpensAt()));
            vars.put("closes", Labels.at(assessment.getClosesAt()));
            messages.add(new Notifier.ToStudent(student.studentId(), student.userId(), "assessment.published", vars, Notifier.studentLink(assessment.getId())));
        }
        notifier.toStudents(messages);
    }

    private static String kindWord(Assessment assessment) {
        if (assessment.isQuiz()) {
            return "quiz";
        }
        return "assignment";
    }

    /** Close early (AB-01d): no more attempts or uploads. */
    public AssessmentView close(CurrentUser cu, UUID id) {
        Assessment assessment = find(id);
        CourseSeat seat = access.seat(cu, assessment.getCourseId());
        CourseAccess.requireLecturer(seat);
        if (assessment.isDraft()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_published", "A draft is not open: delete it instead.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            Assessment fresh = find(id);
            fresh.setStatus(Assessment.Status.CLOSED);
            fresh.setClosedAt(clock.instant());
            fresh.setUpdatedAt(clock.instant());
            assessments.save(fresh);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_CLOSED", "assessment", fresh.getId(),
                    actor.name() + " closed " + fresh.getCourseCode() + " " + fresh.getTitle() + " early", null, null));
        });
        return view(cu, find(id), seat);
    }

    /** Deletes a draft (with its question list or rubric). */
    public void delete(CurrentUser cu, UUID id) {
        Assessment assessment = find(id);
        CourseAccess.requireLecturer(access.seat(cu, assessment.getCourseId()));
        if (!assessment.isDraft()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_draft", "Only a draft can be deleted. Close " + assessment.getTitle() + " instead.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            quizQuestions.deleteForQuiz(id);
            levels.deleteForAssessment(id);
            criteria.deleteForAssessment(id);
            assessments.delete(find(id));
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_DELETED", "assessment", id,
                    actor.name() + " deleted the draft " + assessment.getCourseCode() + " " + assessment.getTitle(), null, null));
        });
    }

    /** A copy as a new draft "… (copy)" with the same settings, questions or rubric. */
    public AssessmentView duplicate(CurrentUser cu, UUID id) {
        Assessment original = find(id);
        CourseSeat seat = access.seat(cu, original.getCourseId());
        CourseAccess.requireLecturer(seat);
        Term term = access.currentTerm();
        Assessment copy = tx.execute(status -> copyOf(original, term));
        return view(cu, copy, seat);
    }

    private Assessment copyOf(Assessment original, Term term) {
        Assessment copy = new Assessment();
        copy.setId(UUID.randomUUID());
        copy.setKind(original.getKind());
        copy.setCourseId(original.getCourseId());
        copy.setCourseCode(original.getCourseCode());
        copy.setCourseTitle(original.getCourseTitle());
        copy.setSemesterId(term.semesterId());
        copy.setSessionId(term.sessionId());
        copy.setSessionName(term.sessionName());
        copy.setTitle(trimTitle(original.getTitle() + " (copy)"));
        copy.setInstructions(original.getInstructions());
        copy.setStatus(Assessment.Status.DRAFT);
        copy.setOpensAt(original.getOpensAt());
        copy.setClosesAt(original.getClosesAt());
        copy.setTotalMarks(original.getTotalMarks());
        copy.setTimeLimitMinutes(original.getTimeLimitMinutes());
        copy.setAttemptLimit(original.getAttemptLimit());
        copy.setShowResults(original.getShowResults());
        copy.setLateRule(original.getLateRule());
        copy.setLatePenaltyPercent(original.getLatePenaltyPercent());
        copy.setLateClosesAt(original.getLateClosesAt());
        copy.setMaxFileMb(original.getMaxFileMb());
        copy.setAllowedTypes(original.getAllowedTypes());
        copy.setMarkingDueOn(original.getMarkingDueOn());
        copy.setBriefKey(original.getBriefKey());
        copy.setBriefFileName(original.getBriefFileName());
        copy.setCreatedById(original.getCreatedById());
        copy.setCreatedByName(original.getCreatedByName());
        copy.setCreatedAt(clock.instant());
        copy.setUpdatedAt(clock.instant());
        assessments.save(copy);
        copyQuestions(original, copy);
        copyRubric(original, copy);
        return copy;
    }

    private static String trimTitle(String title) {
        if (title.length() > 200) {
            return title.substring(0, 200);
        }
        return title;
    }

    private void copyQuestions(Assessment original, Assessment copy) {
        List<QuizQuestion> placed = new ArrayList<>();
        for (QuizQuestion quizQuestion : quizQuestions.forQuiz(original.getId())) {
            QuizQuestion copied = new QuizQuestion();
            copied.setId(UUID.randomUUID());
            copied.setAssessmentId(copy.getId());
            copied.setQuestionId(quizQuestion.getQuestionId());
            copied.setPosition(quizQuestion.getPosition());
            placed.add(copied);
        }
        quizQuestions.saveAll(placed);
    }

    private void copyRubric(Assessment original, Assessment copy) {
        Map<UUID, UUID> newCriterionIds = new HashMap<>();
        for (RubricCriterion criterion : criteria.forAssessment(original.getId())) {
            RubricCriterion copied = new RubricCriterion();
            copied.setId(UUID.randomUUID());
            copied.setAssessmentId(copy.getId());
            copied.setPosition(criterion.getPosition());
            copied.setTitle(criterion.getTitle());
            copied.setMaxMarks(criterion.getMaxMarks());
            criteria.save(copied);
            newCriterionIds.put(criterion.getId(), copied.getId());
        }
        criteria.flush();
        List<RubricLevel> copiedLevels = new ArrayList<>();
        for (RubricLevel level : levels.forAssessment(original.getId())) {
            RubricLevel copied = new RubricLevel();
            copied.setId(UUID.randomUUID());
            copied.setAssessmentId(copy.getId());
            copied.setCriterionId(newCriterionIds.get(level.getCriterionId()));
            copied.setPosition(level.getPosition());
            copied.setLabel(level.getLabel());
            copied.setMarks(level.getMarks());
            copiedLevels.add(copied);
        }
        levels.saveAll(copiedLevels);
    }

    // ------------------------------------------------------------------ views

    Assessment find(UUID id) {
        return assessments.findInTenant(id).orElseThrow(ApiException::notFound);
    }

    AssessmentView view(CurrentUser cu, Assessment assessment, CourseSeat seat) {
        Instant now = clock.instant();
        QuizPart quiz = null;
        AssignmentPart assignment = null;
        if (assessment.isQuiz()) {
            quiz = quizPart(assessment);
        } else {
            assignment = assignmentPart(assessment, seat);
        }
        boolean lecturer = seat.isLecturer();
        boolean draft = assessment.isDraft();
        boolean open = assessment.getStatus() == Assessment.Status.PUBLISHED;
        Can can = new Can(lecturer, lecturer && draft, lecturer && open, lecturer && draft, seat.seat() != CourseAccess.Seat.VIEWER,
                lecturer && !assessment.isQuiz() && !draft);
        return new AssessmentView(
                assessment.getId(),
                assessment.getKind().name(),
                new CourseRef(assessment.getCourseId(), assessment.getCourseCode(), assessment.getCourseTitle()),
                new SemesterRef(assessment.getSemesterId(), access.semesterLabel(assessment.getSemesterId())),
                assessment.getTitle(),
                assessment.getInstructions(),
                assessment.getStatus().name(),
                state(assessment, now),
                stateLabel(assessment, now),
                assessment.getOpensAt(),
                Labels.at(assessment.getOpensAt()),
                assessment.getClosesAt(),
                Labels.at(assessment.getClosesAt()),
                assessment.getWeight(),
                assessment.getTotalMarks(),
                quiz,
                assignment,
                can
        );
    }

    private QuizPart quizPart(Assessment quiz) {
        List<QuizQuestion> placed = quizQuestions.forQuiz(quiz.getId());
        List<UUID> ids = new ArrayList<>();
        for (QuizQuestion quizQuestion : placed) {
            ids.add(quizQuestion.getQuestionId());
        }
        Map<UUID, Question> found = new HashMap<>();
        for (Question question : questions.findAllInTenant(ids)) {
            found.put(question.getId(), question);
        }
        List<QuestionView> list = new ArrayList<>();
        int position = 1;
        for (UUID questionId : ids) {
            Question question = found.get(questionId);
            if (question != null) {
                list.add(QuestionBankService.view(question, List.of(quiz.getTitle()), position));
                position++;
            }
        }
        int attemptLimit = quiz.getAttemptLimit() == null ? 1 : quiz.getAttemptLimit();
        return new QuizPart(quiz.getTimeLimitMinutes(), attemptLimit, quiz.getShowResults(), list);
    }

    private AssignmentPart assignmentPart(Assessment assignment, CourseSeat seat) {
        List<CriterionView> rubric = rubricOf(assignment.getId());
        BriefView brief = null;
        if (assignment.getBriefKey() != null) {
            brief = new BriefView(assignment.getBriefFileName(), storage.presignGet(assignment.getBriefKey(), Duration.ofMinutes(10)));
        }
        List<GroupView> groups = groups(assignment, seat);
        List<String> withoutFacilitator = new ArrayList<>();
        for (GroupView group : groups) {
            if (group.facilitator() == null) {
                withoutFacilitator.add(group.centreName());
            }
        }
        return new AssignmentPart(
                assignment.getLateRule(),
                assignment.getLatePenaltyPercent(),
                assignment.getLateClosesAt(),
                assignment.getMaxFileMb() == null ? 20 : assignment.getMaxFileMb(),
                Arrays.asList(assignment.getAllowedTypes().split(",")),
                assignment.getMarkingDueOn(),
                brief,
                rubric,
                assignment.getTotalMarks(),
                groups,
                withoutFacilitator
        );
    }

    /** The rubric with its levels (two queries). */
    List<CriterionView> rubricOf(UUID assessmentId) {
        Map<UUID, List<LevelView>> levelsByCriterion = new HashMap<>();
        for (RubricLevel level : levels.forAssessment(assessmentId)) {
            levelsByCriterion.computeIfAbsent(level.getCriterionId(), id -> new ArrayList<>())
                    .add(new LevelView(level.getId(), level.getLabel(), level.getMarks()));
        }
        List<CriterionView> out = new ArrayList<>();
        for (RubricCriterion criterion : criteria.forAssessment(assessmentId)) {
            out.add(new CriterionView(criterion.getId(), criterion.getTitle(), criterion.getMaxMarks(),
                    levelsByCriterion.getOrDefault(criterion.getId(), List.of())));
        }
        return out;
    }

    /** AB-05c "Who marks each group": one group per centre with students in the class list, and its facilitator from Staffing. */
    List<GroupView> groups(Assessment assignment, CourseSeat seat) {
        Map<UUID, String> centreNames = new LinkedHashMap<>();
        Map<UUID, Integer> studentsPerCentre = new HashMap<>();
        for (CourseStudent student : peers.classList(assignment.getCourseId(), assignment.getSemesterId())) {
            if (student.centreId() == null) {
                continue;
            }
            centreNames.putIfAbsent(student.centreId(), student.centreName());
            studentsPerCentre.merge(student.centreId(), 1, Integer::sum);
        }
        Map<UUID, UUID> facilitatorByCentre = new HashMap<>();
        for (CentreFacilitator facilitator : seat.facilitators()) {
            facilitatorByCentre.put(facilitator.centreId(), facilitator.userId());
        }
        Map<UUID, String> facilitatorNames = staffNames("FACILITATOR");
        List<GroupView> out = new ArrayList<>();
        for (Map.Entry<UUID, String> centre : centreNames.entrySet()) {
            UUID facilitatorId = facilitatorByCentre.get(centre.getKey());
            Person facilitator = null;
            if (facilitatorId != null) {
                facilitator = new Person(facilitatorId, facilitatorNames.get(facilitatorId));
            }
            out.add(new GroupView(centre.getKey(), centre.getValue(), facilitator, studentsPerCentre.get(centre.getKey())));
        }
        out.sort(Comparator.comparing(GroupView::centreName, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    /** Names of every staff member holding a role (one call). */
    Map<UUID, String> staffNames(String role) {
        Map<UUID, String> names = new HashMap<>();
        try {
            for (com.odel.assessment.dto.PeerDtos.StaffMember member : peers.staff(role)) {
                names.put(member.id(), member.fullName());
            }
        } catch (RuntimeException e) {
            return names;
        }
        return names;
    }
}
