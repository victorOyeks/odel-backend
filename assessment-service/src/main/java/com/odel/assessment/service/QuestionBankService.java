package com.odel.assessment.service;

import com.odel.assessment.dto.BankDtos.*;
import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.AttemptAnswer;
import com.odel.assessment.entity.Question;
import com.odel.assessment.entity.QuizQuestion;
import com.odel.assessment.repository.*;
import com.odel.assessment.service.CourseAccess.CourseSeat;
import com.odel.common.ApiException;
import com.odel.common.PageResponse;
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

/** A course's question bank (AB-03b … AB-03i): four question types, checked before they are saved. */
@Service
public class QuestionBankService {
    private final QuestionRepository questions;
    private final QuizQuestionRepository quizQuestions;
    private final AssessmentRepository assessments;
    private final AttemptAnswerRepository answers;
    private final CourseAccess access;
    private final AttemptService attemptService;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public QuestionBankService(QuestionRepository questions, QuizQuestionRepository quizQuestions, AssessmentRepository assessments,
                               AttemptAnswerRepository answers, CourseAccess access, AttemptService attemptService, AuditService audit,
                               TransactionTemplate tx, Clock clock) {
        this.questions = questions;
        this.quizQuestions = quizQuestions;
        this.assessments = assessments;
        this.answers = answers;
        this.access = access;
        this.attemptService = attemptService;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** One page of the bank with live search, type and topic filters. */
    public PageResponse<QuestionView> bank(CurrentUser cu, UUID courseId, String search, String type, String topic, int page, int size) {
        access.seat(cu, courseId);
        String like = "";
        if (search != null && !search.isBlank()) {
            like = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
        }
        String topicFilter = "";
        if (topic != null && !topic.isBlank()) {
            topicFilter = topic.trim().toLowerCase(Locale.ROOT);
        }
        Question.Type typeFilter = parseTypeOrNull(type);
        Page<Question> found = questions.bank(courseId, like, typeFilter, topicFilter, PageRequest.of(Math.max(page, 0), Paging.size(size)));
        Map<UUID, List<String>> usedIn = usedIn(found.getContent());
        List<QuestionView> items = new ArrayList<>();
        for (Question question : found.getContent()) {
            items.add(view(question, usedIn.getOrDefault(question.getId(), List.of()), null));
        }
        return new PageResponse<>(items, found.getNumber(), found.getSize(), found.getTotalElements());
    }

    /** Adds a question to the course's bank (lecturer). */
    public QuestionView create(CurrentUser cu, UUID courseId, QuestionIn in) {
        CourseSeat seat = access.seat(cu, courseId);
        CourseAccess.requireLecturer(seat);
        Question question = new Question();
        question.setId(UUID.randomUUID());
        question.setCourseId(courseId);
        question.setCreatedById(cu.userId());
        question.setCreatedAt(clock.instant());
        apply(question, in);
        questions.save(question);
        return view(question, List.of(), null);
    }

    /**
     * Edits a question. Once students have answered it in a quiz only the answer key may change; that change re-marks every
     * submitted attempt and is audited (AB-02b).
     */
    public QuestionView update(CurrentUser cu, UUID questionId, QuestionIn in) {
        Question found = questions.findInTenant(questionId).filter(question -> !question.isDeleted()).orElseThrow(ApiException::notFound);
        CourseSeat seat = access.seat(cu, found.getCourseId());
        CourseAccess.requireLecturer(seat);
        AuditService.Actor actor = access.actor(cu);
        return tx.execute(status -> updateQuestion(questionId, in, seat, actor));
    }

    private QuestionView updateQuestion(UUID questionId, QuestionIn in, CourseSeat seat, AuditService.Actor actor) {
        Question question = questions.findInTenant(questionId).orElseThrow(ApiException::notFound);
        List<AttemptAnswer> given = answers.forQuestion(questionId);
        if (given.isEmpty()) {
            apply(question, in);
            questions.save(question);
            return view(question, List.of(), null);
        }
        requireOnlyAnswerKeyChanged(question, in);
        apply(question, in);
        questions.save(question);
        attemptService.remarkQuestion(question, given);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_ANSWER_KEY_CHANGED", "question", question.getId(),
                actor.name() + " changed the answer key of a " + seat.code() + " question; " + Labels.plural(given.size(), "answer", "answers") + " re-marked",
                null, Map.of("answer", String.valueOf(question.getAnswer()), "acceptedAnswers", String.valueOf(question.getAcceptedAnswers()))));
        return view(question, List.of(), null);
    }

    /** Removes a question from the bank; quizzes that use it keep it. */
    public void delete(CurrentUser cu, UUID questionId) {
        Question question = questions.findInTenant(questionId).filter(found -> !found.isDeleted()).orElseThrow(ApiException::notFound);
        CourseAccess.requireLecturer(access.seat(cu, question.getCourseId()));
        question.setDeleted(true);
        question.setUpdatedAt(clock.instant());
        questions.save(question);
    }

    private static void requireOnlyAnswerKeyChanged(Question question, QuestionIn in) {
        boolean sameText = in.text() == null || in.text().trim().equals(question.getText());
        boolean sameOptions = in.options() == null || joinLines(in.options()).equals(question.getOptions());
        boolean sameMarks = in.marks() == null || in.marks().compareTo(question.getMarks()) == 0;
        boolean sameType = in.type() == null || in.type().trim().equalsIgnoreCase(question.getType().name());
        if (!sameText || !sameOptions || !sameMarks || !sameType) {
            throw new ApiException(HttpStatus.CONFLICT, "in_use",
                    "Students have already answered this question. Only its answer key can change now; add a new question instead.");
        }
    }

    /** Checks a question and copies it in; every problem is reported against its field. */
    void apply(Question question, QuestionIn in) {
        if (in == null) {
            throw ApiException.badRequest("invalid", "Fill in the question.");
        }
        Map<String, String> problems = new LinkedHashMap<>();
        Question.Type type = parseType(in.type(), problems);
        String text = in.text() == null ? "" : in.text().trim();
        if (text.isEmpty()) {
            problems.put("text", "Type the question.");
        }
        BigDecimal marks = in.marks() == null ? BigDecimal.ONE : in.marks();
        if (marks.compareTo(new BigDecimal("0.5")) < 0 || marks.compareTo(BigDecimal.valueOf(20)) > 0 || !isHalf(marks)) {
            problems.put("marks", "A question is worth 0.5 to 20 marks (halves allowed).");
        }
        if (type != null) {
            checkAnswer(type, in, problems);
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        question.setType(type);
        question.setText(text);
        question.setMarks(marks);
        question.setTopic(blankToNull(in.topic()));
        question.setModelAnswer(blankToNull(in.modelAnswer()));
        question.setOptions(null);
        question.setAnswer(null);
        question.setAcceptedAnswers(null);
        if (type == Question.Type.MCQ) {
            question.setOptions(joinLines(in.options()));
            question.setAnswer(in.answer().trim());
        }
        if (type == Question.Type.TRUE_FALSE) {
            question.setAnswer(in.answer().trim().toLowerCase(Locale.ROOT));
        }
        if (type == Question.Type.FILL_IN) {
            question.setAcceptedAnswers(joinLines(in.acceptedAnswers()));
        }
        question.setUpdatedAt(clock.instant());
    }

    private static void checkAnswer(Question.Type type, QuestionIn in, Map<String, String> problems) {
        if (type == Question.Type.MCQ) {
            int optionCount = in.options() == null ? 0 : countNonBlank(in.options());
            if (optionCount < 2 || optionCount > 6) {
                problems.put("options", "Give 2 to 6 options.");
                return;
            }
            Integer index = parseIndex(in.answer());
            if (index == null || index < 0 || index >= optionCount) {
                problems.put("answer", "Mark the right option.");
            }
        }
        if (type == Question.Type.TRUE_FALSE) {
            String answer = in.answer() == null ? "" : in.answer().trim().toLowerCase(Locale.ROOT);
            if (!answer.equals("true") && !answer.equals("false")) {
                problems.put("answer", "Choose True or False as the right answer.");
            }
        }
        if (type == Question.Type.FILL_IN) {
            if (in.acceptedAnswers() == null || countNonBlank(in.acceptedAnswers()) == 0) {
                problems.put("acceptedAnswers", "Give at least one accepted answer.");
            }
        }
    }

    private static Question.Type parseType(String type, Map<String, String> problems) {
        Question.Type parsed = parseTypeOrNull(type);
        if (parsed == null) {
            problems.put("type", "Choose multiple choice, true/false, fill in the blank or short answer.");
        }
        return parsed;
    }

    private static Question.Type parseTypeOrNull(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        try {
            return Question.Type.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Integer parseIndex(String answer) {
        if (answer == null) {
            return null;
        }
        try {
            return Integer.parseInt(answer.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int countNonBlank(List<String> values) {
        int count = 0;
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                count++;
            }
        }
        return count;
    }

    static String joinLines(List<String> values) {
        if (values == null) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                kept.add(value.trim().replace("\n", " "));
            }
        }
        return String.join("\n", kept);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    static boolean isHalf(BigDecimal value) {
        return value.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() <= 0;
    }

    /** Which quizzes use each question ("Quiz 1"), in one query. */
    private Map<UUID, List<String>> usedIn(List<Question> list) {
        Map<UUID, List<String>> out = new HashMap<>();
        if (list.isEmpty()) {
            return out;
        }
        List<UUID> ids = new ArrayList<>();
        for (Question question : list) {
            ids.add(question.getId());
        }
        List<QuizQuestion> uses = quizQuestions.usingQuestions(ids);
        Set<UUID> quizIds = new HashSet<>();
        for (QuizQuestion use : uses) {
            quizIds.add(use.getAssessmentId());
        }
        Map<UUID, String> titles = new HashMap<>();
        for (Assessment quiz : assessments.findAllInTenant(quizIds)) {
            titles.put(quiz.getId(), quiz.getTitle());
        }
        for (QuizQuestion use : uses) {
            String title = titles.get(use.getAssessmentId());
            if (title != null) {
                out.computeIfAbsent(use.getQuestionId(), id -> new ArrayList<>()).add(title);
            }
        }
        return out;
    }

    /** Staff view of a question, answers included. */
    public static QuestionView view(Question question, List<String> usedIn, Integer position) {
        return new QuestionView(
                question.getId(),
                question.getType().name(),
                question.getText(),
                optionsOrNull(question),
                question.getAnswer(),
                acceptedOrNull(question),
                question.getModelAnswer(),
                question.getMarks(),
                question.getTopic(),
                usedIn,
                position
        );
    }

    static List<String> optionsOrNull(Question question) {
        if (question.getType() == Question.Type.MCQ) {
            return QuizMarking.lines(question.getOptions());
        }
        if (question.getType() == Question.Type.TRUE_FALSE) {
            return List.of("True", "False");
        }
        return null;
    }

    private static List<String> acceptedOrNull(Question question) {
        if (question.getType() != Question.Type.FILL_IN) {
            return null;
        }
        return QuizMarking.lines(question.getAcceptedAnswers());
    }
}
