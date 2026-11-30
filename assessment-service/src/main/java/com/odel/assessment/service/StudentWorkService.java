package com.odel.assessment.service;

import com.odel.assessment.dto.AssessmentDtos.BriefView;
import com.odel.assessment.dto.AssessmentDtos.CriterionView;
import com.odel.assessment.dto.AssessmentDtos.LevelView;
import com.odel.assessment.dto.AssessmentDtos.UploadLink;
import com.odel.assessment.dto.PeerDtos.StudentRef;
import com.odel.assessment.dto.StudentDtos.*;
import com.odel.assessment.entity.*;
import com.odel.assessment.repository.*;
import com.odel.common.ApiException;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

/**
 * The student's assessments (AS-01, AS-02, AS-08 … AS-17b): her list by due date, one quiz or assignment with her state, the upload
 * with its size and type checks and late rule, the receipt, asking for more time, and her coursework.
 */
@Service
public class StudentWorkService {
    private static final String RECEIPT_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration LINK = Duration.ofMinutes(15);
    private final AssessmentRepository assessments;
    private final AttemptRepository attempts;
    private final SubmissionRepository submissions;
    private final SubmissionMarkRepository submissionMarks;
    private final ExtensionRepository extensions;
    private final ExtraAttemptRepository extraAttempts;
    private final CourseworkSentRepository sent;
    private final StudentAccess studentAccess;
    private final CourseAccess courseAccess;
    private final AssessmentService assessmentService;
    private final CourseworkMarks marks;
    private final OriginalityService originality;
    private final StorageService storage;
    private final Notifier notifier;
    private final TransactionTemplate tx;
    private final Clock clock;

    public StudentWorkService(AssessmentRepository assessments, AttemptRepository attempts, SubmissionRepository submissions,
                              SubmissionMarkRepository submissionMarks, ExtensionRepository extensions, ExtraAttemptRepository extraAttempts,
                              CourseworkSentRepository sent, StudentAccess studentAccess, CourseAccess courseAccess,
                              AssessmentService assessmentService, CourseworkMarks marks, OriginalityService originality, StorageService storage,
                              Notifier notifier, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.attempts = attempts;
        this.submissions = submissions;
        this.submissionMarks = submissionMarks;
        this.extensions = extensions;
        this.extraAttempts = extraAttempts;
        this.sent = sent;
        this.studentAccess = studentAccess;
        this.courseAccess = courseAccess;
        this.assessmentService = assessmentService;
        this.marks = marks;
        this.originality = originality;
        this.storage = storage;
        this.notifier = notifier;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ list (AS-01)

    /** Her quizzes and assignments this semester by due date; filter ALL, TODO or DONE. */
    public MyList list(CurrentUser cu, String filter) {
        StudentRef student = studentAccess.student(cu);
        CourseAccess.Term term = courseAccess.currentTerm();
        List<UUID> courseIds = studentAccess.registeredCourses(student, term.semesterId());
        if (courseIds.isEmpty()) {
            return new MyList(List.of(), new MyCounts(0, 0, 0));
        }
        List<Assessment> published = assessments.publishedForCourses(courseIds, term.semesterId());
        List<UUID> ids = new ArrayList<>();
        for (Assessment assessment : published) {
            ids.add(assessment.getId());
        }
        Map<UUID, List<Attempt>> myAttempts = new HashMap<>();
        Map<UUID, Submission> mySubmissions = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Attempt attempt : attempts.forStudentIn(ids, student.id())) {
                myAttempts.computeIfAbsent(attempt.getAssessmentId(), id -> new ArrayList<>()).add(attempt);
            }
            for (Submission submission : submissions.forStudentIn(ids, student.id())) {
                mySubmissions.put(submission.getAssessmentId(), submission);
            }
        }
        Instant now = clock.instant();
        List<MyItem> all = new ArrayList<>();
        for (Assessment assessment : published) {
            all.add(myItem(assessment, myAttempts.getOrDefault(assessment.getId(), List.of()), mySubmissions.get(assessment.getId()), now));
        }
        return filtered(all, filter);
    }

    private static MyList filtered(List<MyItem> all, String filter) {
        List<MyItem> todo = new ArrayList<>();
        List<MyItem> done = new ArrayList<>();
        for (MyItem item : all) {
            if (isToDo(item.myStatus())) {
                todo.add(item);
            } else {
                done.add(item);
            }
        }
        MyCounts counts = new MyCounts(all.size(), todo.size(), done.size());
        if ("TODO".equalsIgnoreCase(filter)) {
            return new MyList(todo, counts);
        }
        if ("DONE".equalsIgnoreCase(filter)) {
            return new MyList(done, counts);
        }
        return new MyList(all, counts);
    }

    private static boolean isToDo(String myStatus) {
        return myStatus.equals("NOT_STARTED") || myStatus.equals("IN_PROGRESS");
    }

    private static MyItem myItem(Assessment assessment, List<Attempt> myAttempts, Submission submission, Instant now) {
        String state = AssessmentService.state(assessment, now);
        String status;
        String label;
        String score = null;
        if (assessment.isQuiz()) {
            Attempt running = AttemptService.runningAttempt(myAttempts);
            BigDecimal best = bestScore(myAttempts);
            if (running != null) {
                status = "IN_PROGRESS";
                label = "In progress · resume";
            } else if (best != null) {
                status = "SUBMITTED";
                label = "Submitted";
                if (AttemptService.resultsShown(assessment, myAttempts.get(0), now)) {
                    score = Labels.mark(best) + " of " + Labels.mark(assessment.getTotalMarks());
                }
            } else if (state.equals("CLOSED")) {
                status = "CLOSED_MISSED";
                label = "Closed · not attempted";
            } else {
                status = "NOT_STARTED";
                label = "Not started";
            }
        } else if (submission == null) {
            if (state.equals("CLOSED")) {
                status = "CLOSED_MISSED";
                label = "Closed · not submitted";
            } else {
                status = "NOT_STARTED";
                label = "Not submitted";
            }
        } else if (submission.getStatus() == Submission.Status.RELEASED) {
            status = "MARKED";
            label = "Marked";
            score = Labels.mark(submission.getFinalMark()) + " of " + Labels.mark(assessment.getTotalMarks());
        } else {
            status = submission.isLate() ? "LATE" : "SUBMITTED";
            label = submission.isLate() ? "Submitted late · being marked" : "Submitted · being marked";
        }
        return new MyItem(assessment.getId(), assessment.getKind().name(),
                new CourseRef(assessment.getCourseId(), assessment.getCourseCode(), assessment.getCourseTitle()), assessment.getTitle(), state,
                assessment.getClosesAt(), Labels.at(assessment.getClosesAt()), status, label, score);
    }

    private static BigDecimal bestScore(List<Attempt> myAttempts) {
        BigDecimal best = null;
        for (Attempt attempt : myAttempts) {
            if (attempt.inProgress() || attempt.getScore() == null) {
                continue;
            }
            if (best == null || attempt.getScore().compareTo(best) > 0) {
                best = attempt.getScore();
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ one assessment (AS-02, AS-08, E-36b, E-44)

    /** One quiz or assignment with her state. Marks and feedback appear once released. */
    public MyAssessment detail(CurrentUser cu, UUID id) {
        StudentRef student = studentAccess.student(cu);
        Assessment assessment = assessmentService.find(id);
        studentAccess.requireRegistered(student, assessment);
        Instant now = clock.instant();
        MyQuiz quiz = null;
        MyAssignment assignment = null;
        if (assessment.isQuiz()) {
            quiz = myQuiz(assessment, student, now);
        } else {
            assignment = myAssignment(assessment, student, now);
        }
        return new MyAssessment(assessment.getId(), assessment.getKind().name(),
                new CourseRef(assessment.getCourseId(), assessment.getCourseCode(), assessment.getCourseTitle()), assessment.getTitle(),
                assessment.getInstructions(), AssessmentService.state(assessment, now), assessment.getOpensAt(), assessment.getClosesAt(),
                Labels.at(assessment.getClosesAt()), assessment.getTotalMarks(), quiz, assignment);
    }

    private MyQuiz myQuiz(Assessment quiz, StudentRef student, Instant now) {
        List<Attempt> mine = attempts.forStudent(quiz.getId(), student.id());
        Optional<ExtraAttempt> extra = extraAttempts.forStudent(quiz.getId(), student.id());
        int limit = AttemptService.attemptLimitFor(quiz, extra);
        Attempt running = AttemptService.runningAttempt(mine);
        String reason = null;
        if (running == null) {
            reason = cannotStartReason(quiz, mine.size(), limit, AttemptService.closesAtFor(quiz, extra), now);
        }
        List<MyAttempt> list = new ArrayList<>();
        for (Attempt attempt : mine) {
            BigDecimal score = null;
            if (AttemptService.resultsShown(quiz, attempt, now)) {
                score = attempt.getScore();
            }
            list.add(new MyAttempt(attempt.getId(), attempt.getNumber(), score, attempt.getSubmittedAt(), attempt.getToMark()));
        }
        UUID activeId = running == null ? null : running.getId();
        return new MyQuiz(quiz.getTimeLimitMinutes(), limit, mine.size(), activeId, running != null || reason == null, reason, list);
    }

    static String cannotStartReason(Assessment quiz, int used, int limit, Instant closesAt, Instant now) {
        if (quiz.getStatus() == Assessment.Status.CLOSED || !now.isBefore(closesAt)) {
            return "Closed on " + Labels.at(closesAt) + ".";
        }
        if (now.isBefore(quiz.getOpensAt())) {
            return "Opens on " + Labels.at(quiz.getOpensAt()) + ".";
        }
        if (used >= limit) {
            return "You have used " + Labels.plural(limit, "attempt", "attempts") + ".";
        }
        return null;
    }

    private MyAssignment myAssignment(Assessment assignment, StudentRef student, Instant now) {
        Submission submission = submissions.forStudent(assignment.getId(), student.id()).orElse(null);
        Extension latest = latestExtension(assignment.getId(), student.id());
        Instant due = dueFor(assignment, latest);
        String reason = cannotSubmitReason(assignment, submission, due, now);
        List<RubricLine> rubric = new ArrayList<>();
        List<CriterionView> criteria = assessmentService.rubricOf(assignment.getId());
        for (CriterionView criterion : criteria) {
            rubric.add(new RubricLine(criterion.title(), criterion.maxMarks()));
        }
        BriefView brief = null;
        if (assignment.getBriefKey() != null) {
            brief = new BriefView(assignment.getBriefFileName(), storage.presignGet(assignment.getBriefKey(), Duration.ofMinutes(10)));
        }
        MyExtension extension = null;
        if (latest != null) {
            extension = new MyExtension(latest.getStatus().name(), latest.getAskedFor(), latest.getNewDueAt(), Labels.at(latest.getNewDueAt()), latest.getNote());
        }
        return new MyAssignment(due, Labels.at(due), assignment.getLateRule(), assignment.getLatePenaltyPercent(), assignment.getLateClosesAt(),
                assignment.getMaxFileMb(), Arrays.asList(assignment.getAllowedTypes().split(",")), brief, rubric,
                mySubmission(submission, criteria), extension, reason == null, reason);
    }

    private MySubmission mySubmission(Submission submission, List<CriterionView> criteria) {
        if (submission == null) {
            return null;
        }
        // Marks and feedback reach her only once released.
        String status = "SUBMITTED";
        BigDecimal mark = null;
        BigDecimal penalty = null;
        BigDecimal finalMark = null;
        String feedback = null;
        List<CriterionResult> results = null;
        if (submission.getStatus() == Submission.Status.RELEASED) {
            status = "MARKED";
            mark = submission.getMark();
            penalty = submission.getPenalty();
            finalMark = submission.getFinalMark();
            feedback = submission.getFeedback();
            results = criterionResults(submission, criteria);
        }
        return new MySubmission(
                submission.getId(),
                submission.getFileName(),
                submission.getSizeBytes(),
                submission.getSubmittedAt(),
                Labels.at(submission.getSubmittedAt()),
                submission.isLate(),
                submission.getVersion(),
                submission.getReceiptCode(),
                status,
                mark,
                penalty,
                finalMark,
                feedback,
                results
        );
    }

    private List<CriterionResult> criterionResults(Submission submission, List<CriterionView> criteria) {
        Map<UUID, SubmissionMark> chosen = new HashMap<>();
        for (SubmissionMark mark : submissionMarks.forSubmission(submission.getId())) {
            chosen.put(mark.getCriterionId(), mark);
        }
        List<CriterionResult> out = new ArrayList<>();
        for (CriterionView criterion : criteria) {
            SubmissionMark mark = chosen.get(criterion.id());
            String levelLabel = null;
            BigDecimal awarded = null;
            String comment = null;
            if (mark != null) {
                awarded = mark.getMarks();
                comment = mark.getComment();
                for (LevelView level : criterion.levels()) {
                    if (level.id().equals(mark.getLevelId())) {
                        levelLabel = level.label();
                    }
                }
            }
            out.add(new CriterionResult(criterion.title(), criterion.maxMarks(), levelLabel, awarded, comment));
        }
        return out;
    }

    Extension latestExtension(UUID assessmentId, UUID studentId) {
        List<Extension> list = extensions.forStudent(assessmentId, studentId);
        if (list.isEmpty()) {
            return null;
        }
        return list.get(0);
    }

    /** Her due time: the assignment's, or her approved extension's when later. */
    static Instant dueFor(Assessment assignment, Extension extension) {
        boolean approved = extension != null && extension.getStatus() == Extension.Status.APPROVED && extension.getNewDueAt() != null;
        if (approved && extension.getNewDueAt().isAfter(assignment.getClosesAt())) {
            return extension.getNewDueAt();
        }
        return assignment.getClosesAt();
    }

    /**
     * Why she cannot upload now, or null. Before her due time she may upload and upload again; after it, late work is taken once
     * (no replacing) while the late rule allows; otherwise it is closed.
     */
    static String cannotSubmitReason(Assessment assignment, Submission existing, Instant due, Instant now) {
        if (assignment.getStatus() == Assessment.Status.CLOSED) {
            return assignment.getTitle() + " was closed by your lecturer.";
        }
        if (now.isBefore(assignment.getOpensAt())) {
            return assignment.getTitle() + " opens on " + Labels.at(assignment.getOpensAt()) + ".";
        }
        if (now.isBefore(due)) {
            return null;
        }
        if (existing != null) {
            return "The due date (" + Labels.at(due) + ") has passed, so your work can no longer change.";
        }
        boolean lateAllowed = "ACCEPT".equals(assignment.getLateRule()) && assignment.getLateClosesAt() != null
                && now.isBefore(assignment.getLateClosesAt());
        if (lateAllowed) {
            return null;
        }
        Instant askUntil = assignment.getClosesAt().plus(Duration.ofDays(7));
        if (now.isBefore(askUntil)) {
            return assignment.getTitle() + " closed on " + Labels.at(due) + ". Ask your lecturer for more time, with proof, until " + Labels.day(askUntil) + ".";
        }
        return assignment.getTitle() + " closed on " + Labels.at(due) + ".";
    }

    // ------------------------------------------------------------------ upload (AS-09 … AS-12, E-40 … E-44)

    /** A link to upload her file straight to storage, after the size, type and deadline checks. */
    public UploadLink uploadLink(CurrentUser cu, UUID id, UploadIn in) {
        StudentRef student = studentAccess.student(cu);
        Assessment assignment = assignment(id);
        studentAccess.requireRegistered(student, assignment);
        requireCanSubmit(assignment, student);
        String extension = checkFile(assignment, in == null ? null : in.fileName(), in == null ? null : in.size());
        String key = keyPrefix(assignment, student) + UUID.randomUUID() + "." + extension;
        String url = storage.presignPut(key, LINK);
        return new UploadLink(key, url, "PUT", Map.of("Content-Type", contentType(extension)), clock.instant().plus(LINK));
    }

    /** Records her upload and gives her the receipt (shown and emailed). The originality check runs in the background. */
    public Receipt submit(CurrentUser cu, UUID id, SubmitIn in) {
        StudentRef student = studentAccess.student(cu);
        Assessment assignment = assignment(id);
        studentAccess.requireRegistered(student, assignment);
        if (in == null || in.key() == null || !in.key().startsWith(keyPrefix(assignment, student)) || in.key().contains("..")) {
            throw ApiException.badRequest("invalid", "Upload your file again.");
        }
        String fileName = in.fileName() == null ? "work." + TextExtractor.extension(in.key()) : in.fileName().replaceAll("^.*[/\\\\]", "");
        checkFile(assignment, fileName, null);
        OptionalLong size = storage.size(in.key());
        if (size.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "upload_missing", "We could not find your uploaded file. Upload it again.");
        }
        checkFile(assignment, fileName, size.getAsLong());
        Submission saved = tx.execute(status -> saveSubmission(assignment, student, cu.userId(), in.key(), fileName, size.getAsLong()));
        sendReceipt(assignment, saved);
        return receipt(saved);
    }

    private Submission saveSubmission(Assessment assignment, StudentRef student, UUID userId, String key, String fileName, long size) {
        Instant now = clock.instant();
        Submission existing = submissions.forStudent(assignment.getId(), student.id()).orElse(null);
        Instant due = dueFor(assignment, latestExtension(assignment.getId(), student.id()));
        String reason = cannotSubmitReason(assignment, existing, due, now);
        if (reason != null) {
            throw new ApiException(HttpStatus.CONFLICT, "closed", reason);
        }
        Submission submission = existing;
        if (submission == null) {
            submission = new Submission();
            submission.setId(UUID.randomUUID());
            submission.setAssessmentId(assignment.getId());
            submission.setCourseId(assignment.getCourseId());
            submission.setStudentId(student.id());
            submission.setVersion(0);
        } else {
            originality.forget(submission.getId());
            submissionMarks.deleteForSubmission(submission.getId());
        }
        submission.setUserId(userId);
        submission.setMatricNumber(student.matricNumber());
        submission.setFullName(student.fullName());
        submission.setCentreId(student.centreId());
        submission.setCentreName(student.centreName());
        submission.setFileKey(key);
        submission.setFileName(fileName);
        submission.setSizeBytes(size);
        submission.setVersion(submission.getVersion() + 1);
        submission.setReceiptCode(receiptCode());
        submission.setSubmittedAt(now);
        submission.setLate(now.isAfter(due));
        submission.setStatus(Submission.Status.SUBMITTED);
        submission.setMark(null);
        submission.setPenalty(null);
        submission.setFinalMark(null);
        submission.setFeedback(null);
        submission.setMarkedById(null);
        submission.setMarkedByName(null);
        submission.setMarkedAt(null);
        submission.setOriginalityStatus("PENDING");
        submission.setSimilarityPercent(null);
        submission.setFlagged(false);
        submission.setOriginalityDecision(null);
        submission.setOriginalityNote(null);
        submission.setCheckedAt(null);
        submissions.save(submission);
        return submission;
    }

    private void requireCanSubmit(Assessment assignment, StudentRef student) {
        Submission existing = submissions.forStudent(assignment.getId(), student.id()).orElse(null);
        Instant due = dueFor(assignment, latestExtension(assignment.getId(), student.id()));
        String reason = cannotSubmitReason(assignment, existing, due, clock.instant());
        if (reason != null) {
            throw new ApiException(HttpStatus.CONFLICT, "closed", reason);
        }
    }

    /** The file's extension when its type and size are allowed (size null: not known yet). */
    static String checkFile(Assessment assignment, String fileName, Long size) {
        String extension = TextExtractor.extension(fileName);
        List<String> allowed = Arrays.asList(assignment.getAllowedTypes().split(","));
        if (!allowed.contains(extension)) {
            throw ApiException.badRequest("wrong_type", "Upload a " + typesInWords(allowed) + " file.");
        }
        if (size == null) {
            return extension;
        }
        long limit = (long) assignment.getMaxFileMb() * 1024 * 1024;
        if (size > limit) {
            long megabytes = Math.max(1, Math.round(size / (1024.0 * 1024.0)));
            throw ApiException.badRequest("file_too_large", "Your file is " + megabytes + " MB; the limit is " + assignment.getMaxFileMb()
                    + " MB. Save it smaller (for example as PDF) and try again.");
        }
        return extension;
    }

    /** "PDF, DOCX or TXT". */
    static String typesInWords(List<String> types) {
        List<String> upper = new ArrayList<>();
        for (String type : types) {
            upper.add(type.toUpperCase(Locale.ROOT));
        }
        if (upper.size() == 1) {
            return upper.get(0);
        }
        return String.join(", ", upper.subList(0, upper.size() - 1)) + " or " + upper.get(upper.size() - 1);
    }

    private static String contentType(String extension) {
        if (extension.equals("pdf")) {
            return "application/pdf";
        }
        if (extension.equals("docx")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (extension.equals("txt")) {
            return "text/plain";
        }
        if (extension.equals("png")) {
            return "image/png";
        }
        return "image/jpeg";
    }

    private static String keyPrefix(Assessment assignment, StudentRef student) {
        return "assessments/" + TenantContext.require() + "/" + assignment.getId() + "/" + student.id() + "/";
    }

    static String receiptCode() {
        StringBuilder code = new StringBuilder("RC-");
        for (int i = 0; i < 6; i++) {
            code.append(RECEIPT_LETTERS.charAt(RANDOM.nextInt(RECEIPT_LETTERS.length())));
        }
        return code.toString();
    }

    private static Receipt receipt(Submission submission) {
        return new Receipt(submission.getReceiptCode(), submission.getSubmittedAt(), Labels.at(submission.getSubmittedAt()), submission.isLate(),
                submission.getVersion(), submission.getFileName(), submission.getSizeBytes());
    }

    private void sendReceipt(Assessment assignment, Submission submission) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("courseCode", assignment.getCourseCode());
        vars.put("title", assignment.getTitle());
        vars.put("fileName", submission.getFileName());
        vars.put("receiptCode", submission.getReceiptCode());
        vars.put("submittedAt", Labels.at(submission.getSubmittedAt()));
        String lateLine = "It was handed in on time.";
        if (submission.isLate()) {
            lateLine = "It was handed in after the due date and is marked late.";
        }
        vars.put("lateLine", lateLine);
        notifier.toStudents(List.of(new Notifier.ToStudent(submission.getStudentId(), submission.getUserId(), "assessment.submitted", vars,
                Notifier.studentLink(assignment.getId()))));
    }

    private Assessment assignment(UUID id) {
        Assessment assessment = assessmentService.find(id);
        if (assessment.isQuiz()) {
            throw ApiException.notFound();
        }
        return assessment;
    }

    // ------------------------------------------------------------------ more time (AS-14, AS-15)

    /** She asks for more time: up to 7 days after the due date, one request at a time. */
    public MyExtension requestExtension(CurrentUser cu, UUID id, ExtensionRequestIn in) {
        StudentRef student = studentAccess.student(cu);
        Assessment assignment = assignment(id);
        studentAccess.requireRegistered(student, assignment);
        if (in == null || in.reason() == null || in.reason().isBlank()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Tell your lecturer why you need more time.", Map.of("reason", "Tell your lecturer why you need more time."));
        }
        if (in.askedFor() == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the date you are asking for.", Map.of("askedFor", "Choose the date you are asking for."));
        }
        UUID lecturerId = courseAccess.lecturerOf(assignment.getCourseId());
        Extension saved = tx.execute(status -> saveRequest(assignment, student, cu.userId(), in));
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("student", student.fullName());
        vars.put("courseCode", assignment.getCourseCode());
        vars.put("title", assignment.getTitle());
        vars.put("askedFor", Labels.day(in.askedFor()));
        vars.put("reason", in.reason().trim());
        notifier.toStaff(lecturerId, "assessment.extension_requested", vars, Notifier.staffLink(assignment.getId()) + "/extensions");
        return new MyExtension(saved.getStatus().name(), saved.getAskedFor(), null, null, null);
    }

    private Extension saveRequest(Assessment assignment, StudentRef student, UUID userId, ExtensionRequestIn in) {
        Instant now = clock.instant();
        Instant askUntil = assignment.getClosesAt().plus(Duration.ofDays(7));
        if (now.isAfter(askUntil)) {
            throw new ApiException(HttpStatus.CONFLICT, "too_late", "You could ask for more time until " + Labels.day(askUntil) + ". Speak to your lecturer.");
        }
        for (Extension earlier : extensions.forStudent(assignment.getId(), student.id())) {
            if (earlier.getStatus() == Extension.Status.REQUESTED) {
                throw new ApiException(HttpStatus.CONFLICT, "already_asked", "You have already asked; your lecturer has not answered yet.");
            }
        }
        Extension extension = new Extension();
        extension.setId(UUID.randomUUID());
        extension.setAssessmentId(assignment.getId());
        extension.setStudentId(student.id());
        extension.setUserId(userId);
        extension.setMatricNumber(student.matricNumber());
        extension.setFullName(student.fullName());
        extension.setReason(in.reason().trim());
        extension.setAskedFor(in.askedFor());
        extension.setAskedAt(now);
        extension.setStatus(Extension.Status.REQUESTED);
        extensions.save(extension);
        return extension;
    }

    // ------------------------------------------------------------------ my coursework (AS-17, AS-17b)

    /** Her coursework per course: each assessment's mark and what it counts for, and whether it has gone to her results. */
    public Coursework coursework(CurrentUser cu, UUID courseIdOrNull) {
        StudentRef student = studentAccess.student(cu);
        CourseAccess.Term term = courseAccess.currentTerm();
        List<UUID> courseIds = studentAccess.registeredCourses(student, term.semesterId());
        if (courseIdOrNull != null) {
            if (!courseIds.contains(courseIdOrNull)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "not_registered", "You are not registered for that course this semester.");
            }
            courseIds = List.of(courseIdOrNull);
        }
        if (courseIds.isEmpty()) {
            return new Coursework(List.of());
        }
        List<Assessment> published = assessments.publishedForCourses(courseIds, term.semesterId());
        Map<UUID, List<Assessment>> byCourse = new LinkedHashMap<>();
        for (Assessment assessment : published) {
            byCourse.computeIfAbsent(assessment.getCourseId(), id -> new ArrayList<>()).add(assessment);
        }
        Instant now = clock.instant();
        Map<UUID, CourseworkMarks.Cell> myCells = marks.cells(published, List.of(student.id()), now, true).getOrDefault(student.id(), Map.of());
        List<CourseworkCourse> items = new ArrayList<>();
        for (Map.Entry<UUID, List<Assessment>> course : byCourse.entrySet()) {
            int caTotal = courseAccess.caTotal(course.getKey(), term.sessionId());
            boolean sentToResults = wasSent(course.getKey(), term.semesterId(), student.id());
            items.add(courseworkCourse(course.getValue(), myCells, caTotal, sentToResults));
        }
        return new Coursework(items);
    }

    private boolean wasSent(UUID courseId, UUID semesterId, UUID studentId) {
        for (CourseworkSent row : sent.forCourse(courseId, semesterId)) {
            if (row.getStudentId().equals(studentId)) {
                return true;
            }
        }
        return false;
    }

    private static CourseworkCourse courseworkCourse(List<Assessment> list, Map<UUID, CourseworkMarks.Cell> myCells, int caTotal, boolean sentToResults) {
        List<CourseworkLine> lines = new ArrayList<>();
        BigDecimal ca = BigDecimal.ZERO.setScale(2);
        boolean complete = true;
        for (Assessment assessment : list) {
            if (assessment.getWeight() == null) {
                continue;
            }
            CourseworkMarks.Cell cell = myCells.get(assessment.getId());
            if (cell.mark() == null) {
                complete = false;
            }
            ca = ca.add(cell.counts());
            lines.add(new CourseworkLine(assessment.getTitle(), assessment.getWeight(), cell.mark(), assessment.getTotalMarks(), cell.counts(), cell.tag()));
        }
        Assessment first = list.get(0);
        return new CourseworkCourse(new CourseRef(first.getCourseId(), first.getCourseCode(), first.getCourseTitle()), caTotal, ca, complete, lines, sentToResults);
    }
}
