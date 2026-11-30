package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.PeerDtos.CourseStudent;
import com.odel.assessment.dto.QuizDtos.*;
import com.odel.assessment.entity.*;
import com.odel.assessment.repository.*;
import com.odel.assessment.service.CourseAccess.CourseSeat;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;

/**
 * A quiz for staff (AB-07, AB-07a, AB-07b, MK-05, MK-05b): results by student and by question, another attempt for one student, and
 * marking short answers by hand until "all marked".
 */
@Service
public class QuizResultsService {
    private final AssessmentRepository assessments;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final ExtraAttemptRepository extraAttempts;
    private final CourseAccess access;
    private final AttemptService attemptService;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public QuizResultsService(AssessmentRepository assessments, AttemptRepository attempts, AttemptAnswerRepository answers,
                              ExtraAttemptRepository extraAttempts, CourseAccess access, AttemptService attemptService, PeerClient peers,
                              Notifier notifier, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.attempts = attempts;
        this.answers = answers;
        this.extraAttempts = extraAttempts;
        this.access = access;
        this.attemptService = attemptService;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ AB-07 by student

    /** Each student of the class (a facilitator: his centres) with attempts used, best score and status. */
    public AttemptPage byStudent(CurrentUser cu, UUID quizId, String search, UUID centreId, String status, int page, int size) {
        Assessment quiz = quiz(quizId);
        CourseSeat seat = access.seat(cu, quiz.getCourseId());
        Map<UUID, List<Attempt>> byStudent = new HashMap<>();
        for (Attempt attempt : attempts.forAssessment(quizId)) {
            byStudent.computeIfAbsent(attempt.getStudentId(), id -> new ArrayList<>()).add(attempt);
        }
        Map<UUID, Integer> extra = new HashMap<>();
        for (ExtraAttempt given : extraAttempts.forAssessments(List.of(quizId))) {
            extra.put(given.getStudentId(), given.getExtra());
        }
        int baseLimit = quiz.getAttemptLimit() == null ? 1 : quiz.getAttemptLimit();
        String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<AttemptRow> rows = new ArrayList<>();
        int attempted = 0;
        int notAttempted = 0;
        int toMark = 0;
        for (CourseStudent student : peers.classList(quiz.getCourseId(), quiz.getSemesterId())) {
            if (!seat.marksOrViews(student.centreId()) || (centreId != null && !centreId.equals(student.centreId()))) {
                continue;
            }
            AttemptRow row = row(student, byStudent.getOrDefault(student.studentId(), List.of()), baseLimit + extra.getOrDefault(student.studentId(), 0));
            if (row.status().equals("NOT_ATTEMPTED")) {
                notAttempted++;
            } else {
                attempted++;
            }
            if (row.status().equals("TO_MARK")) {
                toMark++;
            }
            boolean statusMatches = status == null || status.isBlank() || status.equalsIgnoreCase(row.status());
            boolean searchMatches = needle.isEmpty() || student.fullName().toLowerCase(Locale.ROOT).contains(needle)
                    || student.matricNumber().toLowerCase(Locale.ROOT).contains(needle);
            if (statusMatches && searchMatches) {
                rows.add(row);
            }
        }
        rows.sort(Comparator.comparing(row -> row.student().fullName()));
        int pageSize = Paging.size(size);
        int from = Math.min(Math.max(page, 0) * pageSize, rows.size());
        int to = Math.min(from + pageSize, rows.size());
        return new AttemptPage(rows.subList(from, to), Math.max(page, 0), pageSize, rows.size(), new AttemptSummary(attempted, notAttempted, toMark));
    }

    static AttemptRow row(CourseStudent student, List<Attempt> mine, int limit) {
        StudentRef ref = new StudentRef(student.studentId(), student.matricNumber(), student.fullName(), student.centreName());
        BigDecimal best = null;
        boolean running = false;
        boolean waiting = false;
        for (Attempt attempt : mine) {
            if (attempt.inProgress()) {
                running = true;
                continue;
            }
            if (attempt.getToMark() > 0) {
                waiting = true;
            }
            if (best == null || attempt.getScore().compareTo(best) > 0) {
                best = attempt.getScore();
            }
        }
        String status = "SUBMITTED";
        String label = "Submitted";
        if (mine.isEmpty()) {
            status = "NOT_ATTEMPTED";
            label = "Not attempted";
        } else if (running) {
            status = "IN_PROGRESS";
            label = "In progress";
        } else if (waiting) {
            status = "TO_MARK";
            label = "Short answers to mark";
        }
        return new AttemptRow(ref, mine.size(), limit, best, status, label);
    }

    // ------------------------------------------------------------------ AB-07a by question

    /** Per question: percent right (objective questions), the most chosen wrong option, how many answered. */
    public QuestionStats byQuestion(CurrentUser cu, UUID quizId) {
        Assessment quiz = quiz(quizId);
        access.seat(cu, quiz.getCourseId());
        Set<UUID> submitted = new HashSet<>();
        for (Attempt attempt : attempts.forAssessment(quizId)) {
            if (!attempt.inProgress()) {
                submitted.add(attempt.getId());
            }
        }
        Map<UUID, List<AttemptAnswer>> byQuestion = new HashMap<>();
        for (AttemptAnswer answer : answers.forAssessment(quizId)) {
            if (submitted.contains(answer.getAttemptId())) {
                byQuestion.computeIfAbsent(answer.getQuestionId(), id -> new ArrayList<>()).add(answer);
            }
        }
        List<QuestionStat> items = new ArrayList<>();
        int position = 1;
        for (Question question : attemptService.questionsOf(quizId).values()) {
            items.add(stat(question, position, byQuestion.getOrDefault(question.getId(), List.of())));
            position++;
        }
        return new QuestionStats(items);
    }

    static QuestionStat stat(Question question, int position, List<AttemptAnswer> given) {
        int answered = 0;
        int right = 0;
        Map<String, Integer> wrongChoices = new HashMap<>();
        for (AttemptAnswer answer : given) {
            if (answer.getAnswer() == null || answer.getAnswer().isBlank()) {
                continue;
            }
            answered++;
            if (Boolean.TRUE.equals(answer.getRightAnswer())) {
                right++;
            } else if (question.getType() == Question.Type.MCQ) {
                wrongChoices.merge(answer.getAnswer().trim(), 1, Integer::sum);
            }
        }
        Integer percentRight = null;
        if (question.getType() != Question.Type.SHORT_ANSWER && answered > 0) {
            percentRight = (int) Math.round(right * 100.0 / answered);
        }
        return new QuestionStat(position, question.getId(), question.getText(), question.getType().name(), percentRight,
                mostChosenWrong(question, wrongChoices), answered);
    }

    private static String mostChosenWrong(Question question, Map<String, Integer> wrongChoices) {
        String top = null;
        int topCount = 0;
        for (Map.Entry<String, Integer> choice : wrongChoices.entrySet()) {
            if (choice.getValue() > topCount) {
                top = choice.getKey();
                topCount = choice.getValue();
            }
        }
        if (top == null) {
            return null;
        }
        List<String> options = QuizMarking.lines(question.getOptions());
        try {
            int index = Integer.parseInt(top);
            if (index >= 0 && index < options.size()) {
                return "Option " + (char) ('A' + index) + ": " + options.get(index);
            }
        } catch (NumberFormatException ignored) {
            // A stored answer that is not an option number: shown as it is.
        }
        return top;
    }

    // ------------------------------------------------------------------ AB-07b another attempt

    /** One more attempt for one student, with her own close time (lecturer). She is told. */
    public ExtraAttemptView giveAttempt(CurrentUser cu, UUID quizId, ExtraAttemptIn in) {
        Assessment quiz = quiz(quizId);
        CourseAccess.requireLecturer(access.seat(cu, quiz.getCourseId()));
        if (in == null || in.studentId() == null || in.reason() == null || in.reason().isBlank()) {
            throw ApiException.badRequest("invalid", "Choose the student and give a reason.");
        }
        if (in.closesAt() == null || !in.closesAt().isAfter(clock.instant())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a new closing date in the future.", Map.of("closesAt", "Choose a date in the future."));
        }
        CourseStudent student = null;
        for (CourseStudent member : peers.classList(quiz.getCourseId(), quiz.getSemesterId())) {
            if (member.studentId().equals(in.studentId())) {
                student = member;
            }
        }
        if (student == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "not_registered", "That student is not registered for " + quiz.getCourseCode() + ".");
        }
        AuditService.Actor actor = access.actor(cu);
        CourseStudent chosen = student;
        ExtraAttempt saved = tx.execute(status -> saveExtraAttempt(quiz, chosen, in, actor));
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("courseCode", quiz.getCourseCode());
        vars.put("title", quiz.getTitle());
        vars.put("closes", Labels.at(saved.getClosesAt()));
        vars.put("reason", in.reason().trim());
        notifier.toStudents(List.of(new Notifier.ToStudent(chosen.studentId(), chosen.userId(), "assessment.extra_attempt", vars, Notifier.studentLink(quizId))));
        int limit = (quiz.getAttemptLimit() == null ? 1 : quiz.getAttemptLimit()) + saved.getExtra();
        return new ExtraAttemptView(chosen.studentId(), limit, saved.getClosesAt());
    }

    private ExtraAttempt saveExtraAttempt(Assessment quiz, CourseStudent student, ExtraAttemptIn in, AuditService.Actor actor) {
        ExtraAttempt extra = extraAttempts.forStudent(quiz.getId(), student.studentId()).orElse(null);
        if (extra == null) {
            extra = new ExtraAttempt();
            extra.setId(UUID.randomUUID());
            extra.setAssessmentId(quiz.getId());
            extra.setStudentId(student.studentId());
            extra.setExtra(0);
        }
        extra.setExtra(extra.getExtra() + 1);
        extra.setClosesAt(in.closesAt());
        extra.setReason(in.reason().trim());
        extra.setGivenByName(actor.name());
        extra.setGivenAt(clock.instant());
        extraAttempts.save(extra);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_EXTRA_ATTEMPT", "assessment", quiz.getId(),
                actor.name() + " gave " + student.fullName() + " another attempt at " + quiz.getCourseCode() + " " + quiz.getTitle() + " until "
                        + Labels.at(in.closesAt()), null, Map.of("reason", in.reason().trim())));
        return extra;
    }

    // ------------------------------------------------------------------ MK-05 short answers

    /** Short answers of submitted attempts, one question or all; marked "YES", "NO" or "ALL". A facilitator sees his centres. */
    public ShortAnswerPage shortAnswers(CurrentUser cu, UUID quizId, UUID questionId, String marked, int page, int size) {
        Assessment quiz = quiz(quizId);
        CourseSeat seat = access.seat(cu, quiz.getCourseId());
        Map<UUID, Question> shortQuestions = new LinkedHashMap<>();
        Map<UUID, Integer> positions = new HashMap<>();
        int position = 1;
        for (Question question : attemptService.questionsOf(quizId).values()) {
            if (question.getType() == Question.Type.SHORT_ANSWER && (questionId == null || questionId.equals(question.getId()))) {
                shortQuestions.put(question.getId(), question);
                positions.put(question.getId(), position);
            }
            position++;
        }
        int pageSize = Paging.size(size);
        if (shortQuestions.isEmpty()) {
            return new ShortAnswerPage(List.of(), 0, pageSize, 0, 0, 0);
        }
        boolean everyCentre = seat.seat() != CourseAccess.Seat.FACILITATOR;
        Set<UUID> centres = seat.centreIds().isEmpty() ? Set.of(UUID.randomUUID()) : seat.centreIds();
        String filter = markedFilter(marked);
        Page<AttemptAnswer> found = answers.shortAnswers(quizId, shortQuestions.keySet(), filter, everyCentre, centres,
                PageRequest.of(Math.max(page, 0), pageSize));
        long markedCount = answers.shortAnswers(quizId, shortQuestions.keySet(), "YES", everyCentre, centres, PageRequest.of(0, 1)).getTotalElements();
        long toMarkCount = answers.shortAnswers(quizId, shortQuestions.keySet(), "NO", everyCentre, centres, PageRequest.of(0, 1)).getTotalElements();
        Map<UUID, Attempt> attemptsById = attemptsOf(found.getContent());
        List<ShortAnswer> items = new ArrayList<>();
        for (AttemptAnswer answer : found.getContent()) {
            Question question = shortQuestions.get(answer.getQuestionId());
            Attempt attempt = attemptsById.get(answer.getAttemptId());
            StudentRef student = new StudentRef(attempt.getStudentId(), attempt.getMatricNumber(), attempt.getFullName(), attempt.getCentreName());
            items.add(new ShortAnswer(answer.getAttemptId(), question.getId(), positions.get(question.getId()), question.getText(),
                    question.getModelAnswer(), question.getMarks(), student, answer.getAnswer(), answer.getAwarded(), answer.getFeedback()));
        }
        return new ShortAnswerPage(items, found.getNumber(), found.getSize(), found.getTotalElements(), markedCount, toMarkCount);
    }

    private static String markedFilter(String marked) {
        if ("true".equalsIgnoreCase(marked) || "YES".equalsIgnoreCase(marked)) {
            return "YES";
        }
        if ("false".equalsIgnoreCase(marked) || "NO".equalsIgnoreCase(marked)) {
            return "NO";
        }
        return "ALL";
    }

    private Map<UUID, Attempt> attemptsOf(List<AttemptAnswer> list) {
        Set<UUID> ids = new HashSet<>();
        for (AttemptAnswer answer : list) {
            ids.add(answer.getAttemptId());
        }
        Map<UUID, Attempt> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (Attempt attempt : attempts.findAllInTenant(ids)) {
            out.put(attempt.getId(), attempt);
        }
        return out;
    }

    /** Marks one short answer (the lecturer, or the facilitator of the student's centre); the attempt's score follows. */
    public ShortAnswer markShortAnswer(CurrentUser cu, UUID attemptId, UUID questionId, MarkIn in) {
        Attempt attempt = attempts.findInTenant(attemptId).orElseThrow(ApiException::notFound);
        Assessment quiz = quiz(attempt.getAssessmentId());
        CourseSeat seat = access.seat(cu, quiz.getCourseId());
        CourseAccess.requireMarker(seat, attempt.getCentreId(), attempt.getFullName(), attempt.getCentreName());
        if (attempt.inProgress()) {
            throw new ApiException(HttpStatus.CONFLICT, "not_submitted", attempt.getFullName() + " has not submitted this attempt yet.");
        }
        Question question = attemptService.questionsOf(quiz.getId()).get(questionId);
        if (question == null || question.getType() != Question.Type.SHORT_ANSWER) {
            throw ApiException.notFound();
        }
        BigDecimal marks = in == null ? null : in.marks();
        if (marks == null || marks.signum() < 0 || marks.compareTo(question.getMarks()) > 0 || !QuestionBankService.isHalf(marks)) {
            String message = "Give 0 to " + Labels.mark(question.getMarks()) + " marks (halves allowed).";
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", message, Map.of("marks", message));
        }
        String markerName = access.actor(cu).name();
        AttemptAnswer saved = tx.execute(status -> {
            AttemptAnswer answer = answers.find(attemptId, questionId).orElseThrow(ApiException::notFound);
            answer.setAwarded(marks);
            answer.setRightAnswer(marks.compareTo(question.getMarks()) == 0);
            answer.setFeedback(in.feedback() == null ? null : in.feedback().trim());
            answer.setMarkedByName(markerName);
            answer.setMarkedAt(clock.instant());
            answers.save(answer);
            Attempt fresh = attempts.findInTenant(attemptId).orElseThrow(ApiException::notFound);
            AttemptService.rescore(fresh, answers.forAttempt(attemptId));
            attempts.save(fresh);
            return answer;
        });
        StudentRef student = new StudentRef(attempt.getStudentId(), attempt.getMatricNumber(), attempt.getFullName(), attempt.getCentreName());
        return new ShortAnswer(attemptId, questionId, 0, question.getText(), question.getModelAnswer(), question.getMarks(), student,
                saved.getAnswer(), saved.getAwarded(), saved.getFeedback());
    }

    /** MK-05b "All short answers marked": refused while any waits; students are told their final score. */
    public MarkingDone completeShortAnswers(CurrentUser cu, UUID quizId) {
        Assessment quiz = quiz(quizId);
        CourseAccess.requireLecturer(access.seat(cu, quiz.getCourseId()));
        List<Attempt> submitted = new ArrayList<>();
        int waiting = 0;
        for (Attempt attempt : attempts.forAssessment(quizId)) {
            if (!attempt.inProgress()) {
                submitted.add(attempt);
                waiting += attempt.getToMark();
            }
        }
        if (waiting > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "still_to_mark", Labels.plural(waiting, "short answer is", "short answers are") + " still to mark.");
        }
        tx.executeWithoutResult(status -> {
            Assessment fresh = quiz(quizId);
            fresh.setShortAnswersDoneAt(clock.instant());
            assessments.save(fresh);
        });
        Map<UUID, Attempt> bestPerStudent = new LinkedHashMap<>();
        for (Attempt attempt : submitted) {
            Attempt best = bestPerStudent.get(attempt.getStudentId());
            if (best == null || attempt.getScore().compareTo(best.getScore()) > 0) {
                bestPerStudent.put(attempt.getStudentId(), attempt);
            }
        }
        List<Notifier.ToStudent> messages = new ArrayList<>();
        for (Attempt best : bestPerStudent.values()) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("courseCode", quiz.getCourseCode());
            vars.put("title", quiz.getTitle());
            vars.put("score", Labels.mark(best.getScore()));
            vars.put("totalMarks", Labels.mark(quiz.getTotalMarks()));
            messages.add(new Notifier.ToStudent(best.getStudentId(), best.getUserId(), "assessment.quiz_marked", vars, Notifier.studentLink(quizId)));
        }
        notifier.toStudents(messages);
        int markedCount = 0;
        for (AttemptAnswer answer : answers.forAssessment(quizId)) {
            if (answer.getMarkedAt() != null) {
                markedCount++;
            }
        }
        return new MarkingDone(markedCount, messages.size());
    }

    private Assessment quiz(UUID id) {
        Assessment assessment = assessments.findInTenant(id).orElseThrow(ApiException::notFound);
        if (!assessment.isQuiz()) {
            throw ApiException.notFound();
        }
        return assessment;
    }
}
