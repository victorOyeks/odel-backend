package com.odel.assessment.service;

import com.odel.assessment.dto.PeerDtos.StudentRef;
import com.odel.assessment.dto.QuizDtos.*;
import com.odel.assessment.entity.*;
import com.odel.assessment.repository.*;
import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * The student's quiz attempts (AS-03 … AS-07b, E-35 … E-39). The server keeps the clock; every answer is saved on its own, so a
 * dropped connection resumes where it stopped; one tab or device holds the attempt at a time; when time runs out the saved answers
 * are submitted and auto-marked.
 */
@Service
public class AttemptService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AssessmentRepository assessments;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final QuizQuestionRepository quizQuestions;
    private final QuestionRepository questions;
    private final ExtraAttemptRepository extraAttempts;
    private final StudentAccess studentAccess;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AttemptService(AssessmentRepository assessments, AttemptRepository attempts, AttemptAnswerRepository answers,
                          QuizQuestionRepository quizQuestions, QuestionRepository questions, ExtraAttemptRepository extraAttempts,
                          StudentAccess studentAccess, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.attempts = attempts;
        this.answers = answers;
        this.quizQuestions = quizQuestions;
        this.questions = questions;
        this.extraAttempts = extraAttempts;
        this.studentAccess = studentAccess;
        this.tx = tx;
        this.clock = clock;
    }

    /** Start a new attempt, or resume the one in progress (the tab or device asking now takes it over). */
    public AttemptStarted start(CurrentUser cu, UUID assessmentId) {
        StudentRef student = studentAccess.student(cu);
        Assessment quiz = quiz(assessmentId);
        studentAccess.requireRegistered(student, quiz);
        return tx.execute(status -> startOrResume(cu, student, quiz));
    }

    private AttemptStarted startOrResume(CurrentUser cu, StudentRef student, Assessment quiz) {
        Instant now = clock.instant();
        List<Attempt> mine = attempts.forStudent(quiz.getId(), student.id());
        Attempt running = runningAttempt(mine);
        if (running != null && QuizTimer.timeIsUp(running.getEndsAt(), now)) {
            submit(running, true);
            running = null;
        }
        if (running != null) {
            running.setToken(newToken());
            attempts.save(running);
            return started(quiz, running, true);
        }
        Optional<ExtraAttempt> extra = extraAttempts.forStudent(quiz.getId(), student.id());
        Instant closesAt = closesAtFor(quiz, extra);
        requireOpen(quiz, closesAt, now);
        int limit = attemptLimitFor(quiz, extra);
        if (mine.size() >= limit) {
            throw new ApiException(HttpStatus.CONFLICT, "no_attempts_left", "You have used " + attemptsWord(limit) + ".");
        }
        Attempt attempt = new Attempt();
        attempt.setId(UUID.randomUUID());
        attempt.setAssessmentId(quiz.getId());
        attempt.setStudentId(student.id());
        attempt.setUserId(cu.userId());
        attempt.setMatricNumber(student.matricNumber());
        attempt.setFullName(student.fullName());
        attempt.setCentreId(student.centreId());
        attempt.setCentreName(student.centreName());
        attempt.setNumber(mine.size() + 1);
        attempt.setStatus(Attempt.Status.IN_PROGRESS);
        attempt.setToken(newToken());
        attempt.setStartedAt(now);
        attempt.setEndsAt(QuizTimer.endsAt(now, quiz.getTimeLimitMinutes(), closesAt));
        attempts.save(attempt);
        return started(quiz, attempt, false);
    }

    /** Autosave of one answer. Refused once time is up (the attempt is then submitted) or when another tab holds the attempt. */
    public Saved save(CurrentUser cu, UUID attemptId, UUID questionId, AnswerIn in) {
        StudentRef student = studentAccess.student(cu);
        Saved saved = tx.execute(status -> saveAnswer(student, attemptId, questionId, in));
        if (saved == null) {
            throw new TimeUpException();
        }
        return saved;
    }

    /** null when time ran out (the attempt has just been submitted). */
    private Saved saveAnswer(StudentRef student, UUID attemptId, UUID questionId, AnswerIn in) {
        Attempt attempt = ownAttempt(student, attemptId);
        if (!attempt.inProgress()) {
            throw new ApiException(HttpStatus.CONFLICT, "already_submitted", "This attempt is already submitted.");
        }
        if (QuizTimer.timeIsUp(attempt.getEndsAt(), clock.instant())) {
            submit(attempt, true);
            return null;
        }
        requireToken(attempt, in == null ? null : in.token());
        Set<UUID> questionIds = questionIdsOf(attempt.getAssessmentId());
        if (!questionIds.contains(questionId)) {
            throw ApiException.notFound();
        }
        Instant now = clock.instant();
        AttemptAnswer answer = answers.find(attemptId, questionId).orElseGet(() -> newAnswer(attempt, questionId));
        String given = in == null ? null : in.answer();
        if (given != null && given.length() > 5000) {
            given = given.substring(0, 5000);
        }
        answer.setAnswer(given);
        answer.setSavedAt(now);
        answers.save(answer);
        return new Saved(now, QuizTimer.secondsLeft(attempt.getEndsAt(), now));
    }

    /** The student submits; objective answers are marked at once. Submitting twice returns the same result. */
    public AttemptResult submitByStudent(CurrentUser cu, UUID attemptId, TokenIn in) {
        StudentRef student = studentAccess.student(cu);
        return tx.execute(status -> submitOwn(student, attemptId, in));
    }

    private AttemptResult submitOwn(StudentRef student, UUID attemptId, TokenIn in) {
        Attempt attempt = ownAttempt(student, attemptId);
        if (!attempt.inProgress()) {
            return result(attempt);
        }
        boolean timeIsUp = QuizTimer.timeIsUp(attempt.getEndsAt(), clock.instant());
        if (!timeIsUp) {
            requireToken(attempt, in == null ? null : in.token());
        }
        submit(attempt, timeIsUp);
        return result(attempt);
    }

    /** The attempt as the student sees it now (AS-07); an attempt whose time ran out is submitted first. */
    public AttemptResult view(CurrentUser cu, UUID attemptId) {
        StudentRef student = studentAccess.student(cu);
        return tx.execute(status -> viewOwn(student, attemptId));
    }

    private AttemptResult viewOwn(StudentRef student, UUID attemptId) {
        Attempt attempt = ownAttempt(student, attemptId);
        if (attempt.inProgress() && QuizTimer.timeIsUp(attempt.getEndsAt(), clock.instant())) {
            submit(attempt, true);
        }
        return result(attempt);
    }

    /** Submits every attempt whose time ran out (the job, per university, at most 500 at a time). */
    @Transactional
    public int submitExpired(Instant now) {
        List<Attempt> expired = attempts.runningPast(now.minus(QuizTimer.GRACE), PageRequest.of(0, 500));
        for (Attempt attempt : expired) {
            submit(attempt, true);
        }
        return expired.size();
    }

    /** Marks every answer of the attempt (adding empty ones for questions never answered) and works out the score. */
    void submit(Attempt attempt, boolean automatic) {
        Map<UUID, Question> quizQuestionsById = questionsOf(attempt.getAssessmentId());
        Map<UUID, AttemptAnswer> given = new HashMap<>();
        for (AttemptAnswer answer : answers.forAttempt(attempt.getId())) {
            given.put(answer.getQuestionId(), answer);
        }
        List<AttemptAnswer> all = new ArrayList<>();
        for (Question question : quizQuestionsById.values()) {
            AttemptAnswer answer = given.get(question.getId());
            if (answer == null) {
                answer = newAnswer(attempt, question.getId());
                answer.setSavedAt(clock.instant());
            }
            markAutomatically(question, answer);
            all.add(answer);
        }
        answers.saveAll(all);
        attempt.setStatus(Attempt.Status.SUBMITTED);
        attempt.setSubmittedAt(clock.instant());
        attempt.setAutoSubmitted(automatic);
        attempt.setToken(newToken());
        rescore(attempt, all);
        attempts.save(attempt);
    }

    /** An objective answer is marked now; a blank short answer scores 0; a written short answer waits for a marker. */
    static void markAutomatically(Question question, AttemptAnswer answer) {
        boolean blank = answer.getAnswer() == null || answer.getAnswer().isBlank();
        if (question.getType() == Question.Type.SHORT_ANSWER) {
            if (blank) {
                answer.setAwarded(BigDecimal.ZERO);
                answer.setRightAnswer(false);
            }
            return;
        }
        QuizMarking.Mark mark = QuizMarking.mark(question, answer.getAnswer());
        answer.setAwarded(mark.awarded());
        answer.setRightAnswer(mark.right());
    }

    /** Score = the marks awarded so far; toMark = short answers still waiting. */
    static void rescore(Attempt attempt, List<AttemptAnswer> attemptAnswers) {
        BigDecimal score = BigDecimal.ZERO;
        int toMark = 0;
        for (AttemptAnswer answer : attemptAnswers) {
            if (answer.getAwarded() == null) {
                toMark++;
            } else {
                score = score.add(answer.getAwarded());
            }
        }
        attempt.setScore(score);
        attempt.setToMark(toMark);
    }

    /** After an answer key changes: re-mark that question in every submitted attempt and work out their scores again. */
    void remarkQuestion(Question question, List<AttemptAnswer> given) {
        Set<UUID> attemptIds = new HashSet<>();
        for (AttemptAnswer answer : given) {
            attemptIds.add(answer.getAttemptId());
        }
        List<Attempt> touched = attempts.findAllInTenant(attemptIds);
        Set<UUID> submitted = new HashSet<>();
        for (Attempt attempt : touched) {
            if (!attempt.inProgress()) {
                submitted.add(attempt.getId());
            }
        }
        for (AttemptAnswer answer : given) {
            if (submitted.contains(answer.getAttemptId())) {
                markAutomatically(question, answer);
            }
        }
        answers.saveAll(given);
        rescoreAll(touched);
    }

    /** Works out the score of each attempt again from its answers (one query for all the answers). */
    void rescoreAll(Collection<Attempt> list) {
        if (list.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>();
        for (Attempt attempt : list) {
            ids.add(attempt.getId());
        }
        Map<UUID, List<AttemptAnswer>> byAttempt = new HashMap<>();
        for (AttemptAnswer answer : answers.forAttempts(ids)) {
            byAttempt.computeIfAbsent(answer.getAttemptId(), id -> new ArrayList<>()).add(answer);
        }
        for (Attempt attempt : list) {
            if (!attempt.inProgress()) {
                rescore(attempt, byAttempt.getOrDefault(attempt.getId(), List.of()));
            }
        }
        attempts.saveAll(list);
    }

    // ------------------------------------------------------------------ rules and views

    private Assessment quiz(UUID assessmentId) {
        Assessment assessment = assessments.findInTenant(assessmentId).orElseThrow(ApiException::notFound);
        if (!assessment.isQuiz()) {
            throw ApiException.notFound();
        }
        return assessment;
    }

    private Attempt ownAttempt(StudentRef student, UUID attemptId) {
        Attempt attempt = attempts.findInTenant(attemptId).orElseThrow(ApiException::notFound);
        if (!attempt.getStudentId().equals(student.id())) {
            throw ApiException.notFound();
        }
        return attempt;
    }

    private static void requireToken(Attempt attempt, String token) {
        if (token == null || !token.equals(attempt.getToken())) {
            throw new ApiException(HttpStatus.CONFLICT, "attempt_moved",
                    "This quiz is open in another tab or device. Carry on there, or press Resume here.");
        }
    }

    static Attempt runningAttempt(List<Attempt> list) {
        for (Attempt attempt : list) {
            if (attempt.inProgress()) {
                return attempt;
            }
        }
        return null;
    }

    /** Her close time: a later one given with an extra attempt wins. */
    static Instant closesAtFor(Assessment quiz, Optional<ExtraAttempt> extra) {
        if (extra.isPresent() && extra.get().getClosesAt().isAfter(quiz.getClosesAt())) {
            return extra.get().getClosesAt();
        }
        return quiz.getClosesAt();
    }

    static int attemptLimitFor(Assessment quiz, Optional<ExtraAttempt> extra) {
        int limit = quiz.getAttemptLimit() == null ? 1 : quiz.getAttemptLimit();
        if (extra.isPresent()) {
            limit = limit + extra.get().getExtra();
        }
        return limit;
    }

    static void requireOpen(Assessment quiz, Instant closesAt, Instant now) {
        if (quiz.getStatus() == Assessment.Status.CLOSED || !now.isBefore(closesAt)) {
            throw new ApiException(HttpStatus.CONFLICT, "closed", quiz.getTitle() + " closed on " + Labels.at(closesAt) + ".");
        }
        if (now.isBefore(quiz.getOpensAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "not_open", quiz.getTitle() + " opens on " + Labels.at(quiz.getOpensAt()) + ".");
        }
    }

    private static String attemptsWord(int limit) {
        if (limit == 1) {
            return "your attempt";
        }
        if (limit == 2) {
            return "both attempts";
        }
        return "all " + limit + " attempts";
    }

    private static String newToken() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private AttemptAnswer newAnswer(Attempt attempt, UUID questionId) {
        AttemptAnswer answer = new AttemptAnswer();
        answer.setId(UUID.randomUUID());
        answer.setAttemptId(attempt.getId());
        answer.setAssessmentId(attempt.getAssessmentId());
        answer.setQuestionId(questionId);
        return answer;
    }

    private Set<UUID> questionIdsOf(UUID assessmentId) {
        Set<UUID> ids = new HashSet<>();
        for (QuizQuestion placed : quizQuestions.forQuiz(assessmentId)) {
            ids.add(placed.getQuestionId());
        }
        return ids;
    }

    /** The quiz's questions in their order. */
    Map<UUID, Question> questionsOf(UUID assessmentId) {
        List<QuizQuestion> placed = quizQuestions.forQuiz(assessmentId);
        List<UUID> ids = new ArrayList<>();
        for (QuizQuestion quizQuestion : placed) {
            ids.add(quizQuestion.getQuestionId());
        }
        Map<UUID, Question> found = new HashMap<>();
        for (Question question : questions.findAllInTenant(ids)) {
            found.put(question.getId(), question);
        }
        Map<UUID, Question> ordered = new LinkedHashMap<>();
        for (UUID id : ids) {
            if (found.containsKey(id)) {
                ordered.put(id, found.get(id));
            }
        }
        return ordered;
    }

    private AttemptStarted started(Assessment quiz, Attempt attempt, boolean resumed) {
        List<PlayerQuestion> list = new ArrayList<>();
        int position = 1;
        for (Question question : questionsOf(quiz.getId()).values()) {
            list.add(new PlayerQuestion(question.getId(), position, question.getType().name(), question.getText(),
                    QuestionBankService.optionsOrNull(question), question.getMarks()));
            position++;
        }
        Map<UUID, String> saved = new LinkedHashMap<>();
        for (AttemptAnswer answer : answers.forAttempt(attempt.getId())) {
            if (answer.getAnswer() != null) {
                saved.put(answer.getQuestionId(), answer.getAnswer());
            }
        }
        long secondsLeft = QuizTimer.secondsLeft(attempt.getEndsAt(), clock.instant());
        return new AttemptStarted(attempt.getId(), attempt.getNumber(), attempt.getToken(), attempt.getEndsAt(), secondsLeft, resumed, list, saved);
    }

    /** Results are shown after submitting, or only after the close time, as the lecturer chose. */
    static boolean resultsShown(Assessment quiz, Attempt attempt, Instant now) {
        if (attempt.inProgress()) {
            return false;
        }
        if ("AFTER_CLOSE".equals(quiz.getShowResults())) {
            return !now.isBefore(quiz.getClosesAt());
        }
        return true;
    }

    AttemptResult result(Attempt attempt) {
        Assessment quiz = quiz(attempt.getAssessmentId());
        Instant now = clock.instant();
        boolean shown = resultsShown(quiz, attempt, now);
        Long secondsLeft = null;
        if (attempt.inProgress()) {
            secondsLeft = QuizTimer.secondsLeft(attempt.getEndsAt(), now);
        }
        String resultsFrom = null;
        if (!shown && !attempt.inProgress()) {
            resultsFrom = "Your result shows after " + quiz.getTitle() + " closes on " + Labels.at(quiz.getClosesAt()) + ".";
        }
        List<ResultQuestion> list = null;
        BigDecimal score = null;
        if (shown) {
            list = resultQuestions(quiz, attempt);
            score = attempt.getScore();
        }
        return new AttemptResult(attempt.getId(), attempt.getNumber(), attempt.getStatus().name(), attempt.isAutoSubmitted(), secondsLeft,
                score, quiz.getTotalMarks(), attempt.getToMark(), shown, resultsFrom, list);
    }

    private List<ResultQuestion> resultQuestions(Assessment quiz, Attempt attempt) {
        Map<UUID, AttemptAnswer> given = new HashMap<>();
        for (AttemptAnswer answer : answers.forAttempt(attempt.getId())) {
            given.put(answer.getQuestionId(), answer);
        }
        List<ResultQuestion> list = new ArrayList<>();
        int position = 1;
        for (Question question : questionsOf(quiz.getId()).values()) {
            AttemptAnswer answer = given.get(question.getId());
            String yourAnswer = answer == null ? null : answer.getAnswer();
            Boolean right = answer == null ? null : answer.getRightAnswer();
            BigDecimal awarded = answer == null ? null : answer.getAwarded();
            String feedback = answer == null ? null : answer.getFeedback();
            list.add(new ResultQuestion(question.getId(), position, question.getType().name(), question.getText(),
                    QuestionBankService.optionsOrNull(question), question.getMarks(), yourAnswer, right, rightAnswer(question), awarded, feedback));
            position++;
        }
        return list;
    }

    /** The right answer in words: the option's text, True/False, the first accepted answer, or the model answer. */
    static String rightAnswer(Question question) {
        if (question.getType() == Question.Type.MCQ) {
            List<String> options = QuizMarking.lines(question.getOptions());
            int index = Integer.parseInt(question.getAnswer());
            if (index >= 0 && index < options.size()) {
                return options.get(index);
            }
            return null;
        }
        if (question.getType() == Question.Type.TRUE_FALSE) {
            return "true".equals(question.getAnswer()) ? "True" : "False";
        }
        if (question.getType() == Question.Type.FILL_IN) {
            List<String> accepted = QuizMarking.lines(question.getAcceptedAnswers());
            return accepted.isEmpty() ? null : accepted.get(0);
        }
        return question.getModelAnswer();
    }
}
