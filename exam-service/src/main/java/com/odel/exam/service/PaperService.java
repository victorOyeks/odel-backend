package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.ExamDtos.*;
import com.odel.exam.entity.*;
import com.odel.exam.repository.*;
import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.Model.Option;
import com.odel.exam.service.Model.PaperItem;
import com.odel.exam.service.Model.Rule;
import com.odel.exam.service.PaperDrawer.Drawable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The questions an exam draws from (the bank's approved questions before publishing, the frozen snapshot after) and the papers:
 * drawn deterministically per candidate, stored on first draw (unique per exam, student and variant), shown to staff with answers
 * (XO-06) or to cbt-service without them.
 */
@Service
public class PaperService {
    private final ExamRepository exams;
    private final QuestionRepository questions;
    private final BankTopicRepository topics;
    private final PoolRepository pool;
    private final PaperRepository papers;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    /** A published exam's snapshot never changes (it is replaced only with a new paper version), so it is cached by exam and version. */
    private final Map<String, List<PoolQuestion>> frozen = new ConcurrentHashMap<>();

    public PaperService(ExamRepository exams, QuestionRepository questions, BankTopicRepository topics, PoolRepository pool, PaperRepository papers,
                        JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.exams = exams;
        this.questions = questions;
        this.topics = topics;
        this.pool = pool;
        this.papers = papers;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    public static List<Rule> rules(Exam e) {
        return JsonText.list(e.getRules(), Rule.class);
    }

    public static List<UUID> theoryIds(Exam e) {
        return JsonText.list(e.getTheoryIds(), UUID.class);
    }

    /** The bank's approved questions now, as pool entries (not saved). */
    public List<PoolQuestion> live(Exam e) {
        if (e.getBankId() == null) return List.of();
        Map<UUID, String> names = new HashMap<>();
        for (BankTopic t : topics.forBank(e.getBankId())) names.put(t.getId(), t.getName());
        List<PoolQuestion> out = new ArrayList<>();
        for (Question q : questions.approved(e.getBankId())) out.add(entry(e.getId(), q, names.get(q.getTopicId())));
        return out;
    }

    static PoolQuestion entry(UUID examId, Question q, String topicName) {
        PoolQuestion p = new PoolQuestion();
        p.setId(UUID.randomUUID());
        p.setExamId(examId);
        p.setQuestionId(q.getId());
        p.setNumber(q.getNumber());
        p.setVersion(q.getVersion());
        p.setType(q.getType().name());
        p.setTopicId(q.getTopicId());
        p.setTopicName(topicName == null ? "" : topicName);
        p.setDifficulty(q.getDifficulty().name());
        p.setMarks(q.getMarks());
        p.setText(q.getText());
        p.setOptions(q.getOptions());
        p.setMarkingGuide(q.getMarkingGuide());
        return p;
    }

    /** What a draw uses: the snapshot once published, else the bank as it is. */
    public List<PoolQuestion> poolFor(Exam e) {
        if (e.getStatus() == Exam.Status.DRAFT) return live(e);
        return frozen.computeIfAbsent(TenantContext.current() + "|" + e.getId() + "|" + e.getPaperVersion(), k -> List.copyOf(pool.forExam(e.getId())));
    }

    public void forget(UUID examId) {
        frozen.keySet().removeIf(k -> k.contains("|" + examId + "|"));
    }

    public static List<Drawable> drawables(List<PoolQuestion> list) {
        List<Drawable> out = new ArrayList<>(list.size());
        for (PoolQuestion p : list) {
            List<String> ids = JsonText.list(p.getOptions(), Option.class).stream().map(Option::id).toList();
            out.add(new Drawable(p.getQuestionId(), p.getNumber(), p.getType(), p.getTopicId(), p.getDifficulty(), p.getMarks(), ids));
        }
        return out;
    }

    public static List<PaperItem> draw(Exam e, List<PoolQuestion> list, String key) {
        return PaperDrawer.draw(drawables(list), rules(e), theoryIds(e), new PaperDrawer.Settings(e.getSeed(), e.isShuffleQuestions(), e.isShuffleOptions()), key);
    }

    static String key(UUID studentId, int variant) {
        return studentId + ":" + variant;
    }

    /** The sections and questions of a paper; staff see answers, topics and the marking guide. */
    public static List<PaperQuestion> render(List<PaperItem> items, Map<UUID, PoolQuestion> byId, boolean staff) {
        List<PaperQuestion> out = new ArrayList<>();
        for (PaperItem it : items) {
            PoolQuestion p = byId.get(it.q());
            if (p == null) continue;
            List<Option> opts = JsonText.list(p.getOptions(), Option.class);
            Map<String, Option> byOpt = new HashMap<>();
            Map<String, String> bankLabel = new HashMap<>();
            for (int i = 0; i < opts.size(); i++) {
                byOpt.put(opts.get(i).id(), opts.get(i));
                bankLabel.put(opts.get(i).id(), String.valueOf((char) ('A' + i)));
            }
            List<PaperOption> shown = new ArrayList<>();
            for (int i = 0; i < it.o().size(); i++) {
                Option o = byOpt.get(it.o().get(i));
                if (o == null) continue;
                shown.add(new PaperOption(o.id(), String.valueOf((char) ('A' + i)), o.text(), staff ? o.correct() : null, staff ? bankLabel.get(o.id()) : null));
            }
            boolean theory = "THEORY".equals(p.getType());
            Integer choose = theory ? null : "MULTIPLE".equals(p.getType()) ? (int) opts.stream().filter(Option::correct).count() : 1;
            out.add(new PaperQuestion(p.getQuestionId(), it.n(), it.s(), p.getType(), staff ? p.getTopicName() : null, staff ? p.getDifficulty() : null,
                    p.getMarks(), p.getText(), theory ? null : shown, choose, staff && theory ? JsonText.list(p.getMarkingGuide(), GuidePoint.class) : null));
        }
        return out;
    }

    public static List<Section> sections(Exam e, List<PaperItem> items) {
        long a = items.stream().filter(i -> "A".equals(i.s())).count(), b = items.stream().filter(i -> "B".equals(i.s())).count();
        List<Section> out = new ArrayList<>();
        if (a > 0) out.add(new Section("A", "Section A · " + Labels.plural(a, "objective question", "objective questions"), true, null));
        if (b > 0) {
            int n = Math.min(e.getTheoryAnswerCount(), (int) b);
            out.add(new Section("B", "Section B · theory: answer " + n + " of " + b, n >= b, n));
        }
        return out;
    }

    public static String checksum(List<PaperQuestion> questions) {
        return PaperDrawer.sha256(JsonText.write(questions));
    }

    // ---- cbt-service's paper (internal)

    public PaperView candidatePaper(UUID examId, UUID studentId, Integer variantIn, UUID attemptId) {
        if (examId == null || studentId == null) throw ApiException.badRequest("invalid", "examId and studentId are required.");
        int variant = variantIn == null ? 0 : variantIn;
        if (variant < 0 || variant > 20) throw ApiException.badRequest("invalid", "variant is 0 to 20.");
        Exam e = exams.findInTenant(examId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam."));
        if (e.getMode() != Exam.Mode.CBT) throw new ApiException(HttpStatus.CONFLICT, "not_cbt", "This is a paper exam: there is no paper to draw.");
        if (e.getStatus() == Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "not_published", "The " + e.getCourseCode() + " exam is not published yet.");
        List<PoolQuestion> list = poolFor(e);
        Map<UUID, PoolQuestion> byId = new HashMap<>();
        for (PoolQuestion p : list) byId.put(p.getQuestionId(), p);
        Paper paper = papers.find(examId, studentId, variant).orElse(null);
        if (paper == null) paper = create(e, list, studentId, variant, attemptId);
        List<PaperItem> items = JsonText.list(paper.getContent(), PaperItem.class);
        List<PaperQuestion> qs = render(items, byId, false);
        return new PaperView(paper.getId(), e.getId(), studentId, null, null, null, variant, paper.getVersion(), paper.getChecksum(), e.getDurationMinutes(),
                e.getTotalMarks(), sections(e, items), qs);
    }

    /** Draws and stores the paper once: concurrent first calls for the same candidate wait on one lock and read the stored paper. */
    Paper create(Exam e, List<PoolQuestion> list, UUID studentId, int variant, UUID attemptId) {
        return tx.execute(s -> {
            jdbc.queryForObject("select pg_advisory_xact_lock(?)", Object.class, lockKey(e.getId(), studentId, variant));
            Optional<Paper> again = papers.find(e.getId(), studentId, variant);
            if (again.isPresent()) return again.get();
            List<PaperItem> items = draw(e, list, key(studentId, variant));
            Map<UUID, PoolQuestion> byId = new HashMap<>();
            for (PoolQuestion p : list) byId.put(p.getQuestionId(), p);
            Paper p = new Paper();
            p.setId(UUID.randomUUID());
            p.setExamId(e.getId());
            p.setStudentId(studentId);
            p.setVariant(variant);
            p.setVersion(e.getPaperVersion());
            p.setContent(JsonText.write(items));
            p.setChecksum(checksum(render(items, byId, false)));
            p.setAttemptId(attemptId);
            p.setCreatedAt(clock.instant());
            papers.save(p);
            return p;
        });
    }

    static long lockKey(UUID examId, UUID studentId, int variant) {
        return examId.getMostSignificantBits() ^ studentId.getLeastSignificantBits() ^ (31L * variant) ^ studentId.getMostSignificantBits() * 7;
    }
}
