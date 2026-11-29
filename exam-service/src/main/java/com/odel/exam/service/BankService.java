package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.BankDtos.*;
import com.odel.exam.dto.PeerDtos.TaughtCourse;
import com.odel.exam.entity.Bank;
import com.odel.exam.entity.BankTopic;
import com.odel.exam.entity.Question;
import com.odel.exam.repository.BankRepository;
import com.odel.exam.repository.BankTopicRepository;
import com.odel.exam.repository.QuestionRepository;
import com.odel.exam.service.AccessService.Level;
import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.Model.Option;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Question banks (XO-01 … XO-02d) and their questions (XO-03 … XO-03d): create, settings, lock, add and edit, review. */
@Service
public class BankService {
    private final BankRepository banks;
    private final BankTopicRepository topics;
    private final QuestionRepository questions;
    private final Directory directory;
    private final AccessService access;
    private final AuditService audit;
    private final Notifier notifier;
    private final TransactionTemplate tx;
    private final Clock clock;

    public BankService(BankRepository banks, BankTopicRepository topics, QuestionRepository questions, Directory directory, AccessService access,
                       AuditService audit, Notifier notifier, TransactionTemplate tx, Clock clock) {
        this.banks = banks;
        this.topics = topics;
        this.questions = questions;
        this.directory = directory;
        this.access = access;
        this.audit = audit;
        this.notifier = notifier;
        this.tx = tx;
        this.clock = clock;
    }

    /** A bank with its course and what the caller may do on it. */
    public record Ctx(Bank bank, TaughtCourse course, Level level) {
        public boolean manages() {
            return level == Level.MANAGE;
        }
    }

    public Ctx ctx(CurrentUser cu, UUID bankId) {
        Bank b = banks.findInTenant(bankId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that question bank."));
        TaughtCourse t = directory.currentCourse(b.getCourseId());
        return new Ctx(b, t, access.level(cu, t));
    }

    static void requireOpen(Bank b) {
        if (b.getStatus() == Bank.Status.LOCKED) throw new ApiException(HttpStatus.CONFLICT, "bank_locked",
                "The " + b.getCourseCode() + " bank is locked for the exam. Ask the exam officer to unlock it.");
    }

    // ---- XO-01

    public BankList list(CurrentUser cu) {
        access.requireStaff(cu);
        var sem = directory.require(null);
        Map<UUID, Bank> byCourse = banks.all().stream().collect(Collectors.toMap(Bank::getCourseId, Function.identity()));
        List<BankRow> rows = new ArrayList<>();
        for (TaughtCourse t : directory.taught(sem.sessionId())) {
            if (!access.sees(cu, t)) continue;
            Level l;
            try {
                l = access.level(cu, t);
            } catch (ApiException e) {
                continue;
            }
            Bank b = byCourse.get(t.course().id());
            CourseView cv = new CourseView(t.course().id(), t.course().code(), t.course().title());
            if (b == null) {
                rows.add(new BankRow(cv, null, "NONE", 0, 0, new Counts3(0, 0, 0), 0, 0, null, null, "No bank yet", l == Level.MANAGE, false));
                continue;
            }
            List<Question> qs = questions.forBank(b.getId());
            long topicCount = topics.forBank(b.getId()).size();
            rows.add(new BankRow(cv, b.getId(), b.getStatus().name(), qs.stream().filter(q -> q.getStatus() != Question.Status.RETIRED).count(), topicCount,
                    approved(qs, null), count(qs, Question.Status.AWAITING_REVIEW), count(qs, Question.Status.RETURNED),
                    b.getChangedByName() == null ? null : new Change(b.getChangedByName(), b.getChangedAt(), b.getChangedByName() + " · " + Labels.shortDay(b.getChangedAt())),
                    b.getLockedUntil(), b.getStatus() == Bank.Status.LOCKED ? "Locked for exam" : "Open", l == Level.MANAGE,
                    l != Level.READ && b.getStatus() == Bank.Status.OPEN));
        }
        String empty = rows.isEmpty() ? (cu.activeRole() == Role.EXAM_OFFICER ? "No courses yet. Ask the ODeL office to name you as exam officer on Staffing."
                : "No courses yet.") : null;
        return new BankList(rows, empty);
    }

    static long count(List<Question> qs, Question.Status s) {
        return qs.stream().filter(q -> q.getStatus() == s).count();
    }

    static Counts3 approved(List<Question> qs, UUID topicId) {
        long[] c = new long[3];
        for (Question q : qs) {
            if (q.getStatus() != Question.Status.APPROVED || (topicId != null && !topicId.equals(q.getTopicId()))) continue;
            c[q.getDifficulty().ordinal()]++;
        }
        return new Counts3(c[0], c[1], c[2]);
    }

    // ---- XO-01b

    public BankView create(CurrentUser cu, BankIn in) {
        if (in.courseId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the course.", Map.of("courseId", "Choose the course."));
        TaughtCourse t = directory.currentCourse(in.courseId());
        access.manage(cu, t);
        List<String> names = cleanTopics(in.topics() == null ? List.of() : in.topics());
        if (banks.findByCourse(t.course().id()).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "bank_exists",
                t.course().code() + " already has a question bank. Open it from Question banks.");
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        Bank b = new Bank();
        b.setId(UUID.randomUUID());
        b.setCourseId(t.course().id());
        b.setCourseCode(t.course().code());
        b.setCourseTitle(t.course().title());
        b.setStatus(Bank.Status.OPEN);
        b.setVersion(1);
        b.setReviewRequired(in.reviewRequired() == null || in.reviewRequired());
        b.setNextNumber(1);
        b.setCreatedBy(cu.userId());
        b.setCreatedByName(actor.name());
        b.setCreatedAt(now);
        b.setChangedByName(actor.name());
        b.setChangedAt(now);
        tx.executeWithoutResult(s -> {
            banks.save(b);
            int pos = 1;
            for (String n : names) {
                BankTopic tp = new BankTopic();
                tp.setId(UUID.randomUUID());
                tp.setBankId(b.getId());
                tp.setName(n);
                tp.setPosition(pos++);
                topics.save(tp);
            }
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_BANK_CREATED", "bank", b.getId(),
                    "Created the " + b.getCourseCode() + " question bank with " + Labels.plural(names.size(), "topic", "topics"), null, Map.of("topics", names)));
        });
        return view(new Ctx(b, t, access.level(cu, t)), "Question bank created");
    }

    static List<String> cleanTopics(List<String> in) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : in) {
            String n = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
            if (n.isEmpty()) continue;
            if (n.length() > 60) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "A topic name is over 60 characters.", Map.of("topics", "Keep each topic under 60 characters."));
            if (!seen.add(n.toLowerCase(Locale.ROOT))) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "“" + n + "” is there twice.", Map.of("topics", "“" + n + "” is there twice."));
            out.add(n);
        }
        if (out.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Add at least one topic.", Map.of("topics", "Add at least one topic."));
        if (out.size() > 40) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "A bank has at most 40 topics.", Map.of("topics", "A bank has at most 40 topics."));
        return out;
    }

    public BankView get(CurrentUser cu, UUID id) {
        return view(ctx(cu, id), null);
    }

    public BankView view(Ctx c, String message) {
        Bank b = c.bank();
        List<Question> qs = questions.forBank(b.getId());
        List<TopicView> tv = new ArrayList<>();
        for (BankTopic t : topics.forBank(b.getId())) {
            long total = qs.stream().filter(q -> q.getTopicId().equals(t.getId()) && q.getStatus() != Question.Status.RETIRED).count();
            tv.add(new TopicView(t.getId(), t.getName(), t.getPosition(), approved(qs, t.getId()), total));
        }
        long all = qs.stream().filter(q -> q.getStatus() != Question.Status.RETIRED).count();
        long awaiting = count(qs, Question.Status.AWAITING_REVIEW);
        BankCounts counts = new BankCounts(all, count(qs, Question.Status.APPROVED), awaiting, count(qs, Question.Status.RETURNED),
                count(qs, Question.Status.RETIRED), qs.stream().filter(q -> q.getType() == Question.Type.THEORY && q.getStatus() != Question.Status.RETIRED).count());
        LockView lock = b.getStatus() == Bank.Status.LOCKED ? new LockView(b.getLockedAt(), b.getLockedByName(), b.getLockedUntil(),
                "Locked for exam by " + b.getLockedByName() + " · " + Labels.shortDay(b.getLockedAt())) : null;
        String subtitle = Labels.plural(all, "question", "questions") + " · " + Labels.plural(tv.size(), "topic", "topics")
                + (awaiting > 0 ? " · " + awaiting + " awaiting review" : "");
        boolean open = b.getStatus() == Bank.Status.OPEN;
        BankCan can = new BankCan(open && c.level() != Level.READ, open && c.manages(), c.manages(), open && c.manages());
        return new BankView(b.getId(), new CourseView(b.getCourseId(), b.getCourseCode(), b.getCourseTitle()), b.getStatus().name(), b.getVersion(),
                b.isReviewRequired(), tv, counts, lock, subtitle, can, message);
    }

    // ---- XO-02b

    public BankView settings(CurrentUser cu, UUID id, SettingsIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        requireOpen(c.bank());
        List<TopicIn> wanted = in.topics() == null ? List.of() : in.topics();
        cleanTopics(wanted.stream().map(TopicIn::name).toList());
        Map<UUID, BankTopic> existing = topics.forBank(id).stream().collect(Collectors.toMap(BankTopic::getId, Function.identity()));
        Set<UUID> kept = new HashSet<>();
        for (TopicIn t : wanted) if (t.id() != null) {
            if (!existing.containsKey(t.id())) throw ApiException.badRequest("invalid", "A topic is not in this bank. Reload the page.");
            kept.add(t.id());
        }
        for (BankTopic t : existing.values()) {
            if (kept.contains(t.getId())) continue;
            long n = questions.countByTopic(t.getId());
            if (n > 0) throw new ApiException(HttpStatus.CONFLICT, "topic_in_use", t.getName() + " has " + Labels.plural(n, "question", "questions")
                    + ". Move them to another topic first.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            for (BankTopic t : existing.values()) if (!kept.contains(t.getId())) topics.delete(t);
            int pos = 1;
            for (TopicIn t : wanted) {
                BankTopic tp = t.id() == null ? new BankTopic() : existing.get(t.id());
                if (t.id() == null) {
                    tp.setId(UUID.randomUUID());
                    tp.setBankId(id);
                }
                tp.setName(t.name().trim().replaceAll("\\s+", " "));
                tp.setPosition(pos++);
                topics.save(tp);
            }
            Bank b = c.bank();
            if (in.reviewRequired() != null) b.setReviewRequired(in.reviewRequired());
            touch(b, actor.name());
            banks.save(b);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_BANK_SETTINGS_CHANGED", "bank", id,
                    "Changed the " + b.getCourseCode() + " bank's settings", null, Map.of("topics", wanted.stream().map(TopicIn::name).toList(),
                    "reviewRequired", b.isReviewRequired())));
        });
        return view(c, "Bank settings saved");
    }

    void touch(Bank b, String name) {
        b.setChangedByName(name);
        b.setChangedAt(clock.instant());
    }

    // ---- XO-02c

    public BankView lock(CurrentUser cu, UUID id, LockIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Bank b = c.bank();
        if (b.getStatus() == Bank.Status.LOCKED) throw new ApiException(HttpStatus.CONFLICT, "already_locked", "The bank is already locked.");
        if (in != null && in.until() != null && in.until().isBefore(Labels.today(clock))) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a date from today.", Map.of("until", "Choose a date from today."));
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            b.setStatus(Bank.Status.LOCKED);
            b.setVersion(b.getVersion() + 1);
            b.setLockedAt(clock.instant());
            b.setLockedByName(actor.name());
            b.setLockedUntil(in == null ? null : in.until());
            touch(b, actor.name());
            banks.save(b);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_BANK_LOCKED", "bank", id,
                    "Locked the " + b.getCourseCode() + " bank for the exam (version " + b.getVersion() + ")", null, Map.of("version", b.getVersion())));
        });
        return view(c, b.getCourseCode() + " bank locked for the exam");
    }

    public BankView unlock(CurrentUser cu, UUID id, UnlockIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 5 || reason.length() > 500) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why the bank is unlocked.",
                Map.of("reason", "Say why the bank is unlocked (5 to 500 characters)."));
        Bank b = c.bank();
        if (b.getStatus() != Bank.Status.LOCKED) throw new ApiException(HttpStatus.CONFLICT, "not_locked", "The bank is not locked.");
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            b.setStatus(Bank.Status.OPEN);
            b.setLockedAt(null);
            b.setLockedByName(null);
            b.setLockedUntil(null);
            touch(b, actor.name());
            banks.save(b);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_BANK_UNLOCKED", "bank", id,
                    "Unlocked the " + b.getCourseCode() + " bank: " + reason, null, Map.of("reason", reason)));
        });
        return view(c, b.getCourseCode() + " bank unlocked");
    }

    // ---- questions (XO-02, XO-02d)

    public QuestionPage questions(CurrentUser cu, UUID id, String status, UUID topicId, String type, String difficulty, String q, boolean mine, int page, int size) {
        Ctx c = ctx(cu, id);
        List<Question> all = questions.forBank(id);
        Map<UUID, String> topicNames = topicNames(id);
        String st = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Question> pool = mine ? all.stream().filter(x -> cu.userId().equals(x.getAuthorId())).toList() : all;
        List<Question> filtered = pool.stream()
                .filter(x -> st.equals("ALL") ? x.getStatus() != Question.Status.RETIRED : x.getStatus().name().equals(st))
                .filter(x -> topicId == null || topicId.equals(x.getTopicId()))
                .filter(x -> type == null || type.isBlank() || x.getType().name().equalsIgnoreCase(type.trim()))
                .filter(x -> difficulty == null || difficulty.isBlank() || x.getDifficulty().name().equalsIgnoreCase(difficulty.trim()))
                .filter(x -> needle.isEmpty() || x.getText().toLowerCase(Locale.ROOT).contains(needle) || Integer.toString(x.getNumber()).equals(needle))
                .toList();
        int sz = Math.max(1, Math.min(size <= 0 ? 50 : size, 200));
        int from = Math.min(filtered.size(), Math.max(0, page) * sz);
        List<QuestionRow> rows = filtered.subList(from, Math.min(filtered.size(), from + sz)).stream().map(x -> row(x, topicNames)).toList();
        QuestionCounts counts = new QuestionCounts(pool.stream().filter(x -> x.getStatus() != Question.Status.RETIRED).count(),
                count(pool, Question.Status.AWAITING_REVIEW), count(pool, Question.Status.RETURNED), count(pool, Question.Status.APPROVED),
                count(pool, Question.Status.RETIRED));
        return new QuestionPage(rows, Math.max(0, page), sz, filtered.size(), counts);
    }

    Map<UUID, String> topicNames(UUID bankId) {
        return topics.forBank(bankId).stream().collect(Collectors.toMap(BankTopic::getId, BankTopic::getName));
    }

    static QuestionRow row(Question x, Map<UUID, String> topicNames) {
        String text = x.getText().length() > 160 ? x.getText().substring(0, 157) + "…" : x.getText();
        return new QuestionRow(x.getId(), x.getNumber(), text, x.getType().name(), typeLabel(x), new TopicRef(x.getTopicId(), topicNames.get(x.getTopicId())),
                x.getDifficulty().name(), x.getMarks(), x.getStatus().name(), statusLabel(x.getStatus()), x.getUsedInExams(), x.getAuthorName(), x.getUpdatedAt());
    }

    static String typeLabel(Question x) {
        return x.getType() == Question.Type.THEORY ? "Theory · " + Labels.marks(x.getMarks()) : "Objective";
    }

    static String statusLabel(Question.Status s) {
        return switch (s) {
            case AWAITING_REVIEW -> "Awaiting review";
            case APPROVED -> "Approved";
            case RETURNED -> "Returned";
            case RETIRED -> "Retired";
        };
    }

    Question find(UUID bankId, UUID qid) {
        Question q = questions.findInTenant(qid).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that question."));
        if (!q.getBankId().equals(bankId)) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that question.");
        return q;
    }

    public QuestionView question(CurrentUser cu, UUID bankId, UUID qid) {
        Ctx c = ctx(cu, bankId);
        return qview(c, find(bankId, qid), cu, null);
    }

    QuestionView qview(Ctx c, Question q, CurrentUser cu, String message) {
        Map<UUID, String> names = topicNames(c.bank().getId());
        List<Option> opts = JsonText.list(q.getOptions(), Option.class);
        boolean open = c.bank().getStatus() == Bank.Status.OPEN;
        boolean own = cu.userId().equals(q.getAuthorId());
        boolean edit = open && q.getStatus() != Question.Status.RETIRED && (c.manages() || (c.level() == Level.LECTURE && own));
        return new QuestionView(q.getId(), q.getBankId(), q.getNumber(), q.getVersion(), q.getType().name(), q.getText(),
                opts.stream().map(o -> new OptionView(o.id(), o.text(), o.correct())).toList(), new TopicRef(q.getTopicId(), names.get(q.getTopicId())),
                q.getDifficulty().name(), q.getMarks(), JsonText.list(q.getMarkingGuide(), GuidePoint.class), q.getGuideNote(), q.getStatus().name(),
                statusLabel(q.getStatus()), q.getReviewComment(), q.getReviewedByName(), q.getReviewedAt(), new Person(q.getAuthorId(), q.getAuthorName()),
                q.getCreatedAt(), q.getUpdatedAt(), q.getUsedInExams(), null,
                new QuestionCan(edit, open && c.manages() && (q.getStatus() == Question.Status.AWAITING_REVIEW || q.getStatus() == Question.Status.RETURNED), edit),
                message);
    }

    /** A request's question as a draft: options trimmed, true/false given as an answer or as two options. */
    static QuestionRules.Draft draft(QuestionIn in) {
        String type = in.type() == null ? null : in.type().trim().toUpperCase(Locale.ROOT);
        if (type != null && !Set.of("SINGLE", "MULTIPLE", "TRUE_FALSE", "THEORY").contains(type)) type = null;
        List<Option> opts = new ArrayList<>();
        if ("TRUE_FALSE".equals(type)) {
            Boolean ans = in.answer();
            if (ans == null && in.options() != null) for (OptionIn o : in.options()) {
                if (Boolean.TRUE.equals(o.correct()) && o.text() != null) ans = o.text().trim().equalsIgnoreCase("true");
            }
            opts.add(new Option(null, "True", Boolean.TRUE.equals(ans)));
            opts.add(new Option(null, "False", Boolean.FALSE.equals(ans)));
        } else if (in.options() != null) {
            for (OptionIn o : in.options()) if (o.text() != null && !o.text().isBlank()) opts.add(new Option(o.id(), o.text().trim(), Boolean.TRUE.equals(o.correct())));
        }
        Double marks = in.marks();
        if (marks == null && type != null && !"THEORY".equals(type)) marks = 1.0;
        String diff = in.difficulty() == null ? null : QuestionRules.parseDifficulty(in.difficulty());
        return new QuestionRules.Draft(type, in.text() == null ? null : in.text().trim(), opts, marks, in.topicId(), diff,
                in.markingGuide() == null ? List.of() : in.markingGuide());
    }

    public QuestionView create(CurrentUser cu, UUID bankId, QuestionIn in) {
        Ctx c = ctx(cu, bankId);
        access.contribute(cu, c.course());
        requireOpen(c.bank());
        QuestionRules.Draft d = draft(in);
        Map<UUID, String> names = topicNames(bankId);
        Map<String, String> f = QuestionRules.check(d, d.topicId() != null && names.containsKey(d.topicId()));
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        AuditService.Actor actor = access.actor(cu);
        Question q = tx.execute(s -> {
            Bank b = banks.findInTenant(bankId).orElseThrow();
            Question x = add(b, d, in.guideNote(), cu.userId(), actor.name());
            touch(b, actor.name());
            banks.save(b);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTION_ADDED", "question", x.getId(),
                    "Added question " + x.getNumber() + " to the " + b.getCourseCode() + " bank", null, null));
            return x;
        });
        return qview(c, q, cu, "Question " + q.getNumber() + " added" + (q.getStatus() == Question.Status.AWAITING_REVIEW ? " · awaiting review" : ""));
    }

    /** Saves a new question (the bank's next number); used by the editor and the import. The caller saves the bank. */
    Question add(Bank b, QuestionRules.Draft d, String guideNote, UUID authorId, String authorName) {
        Instant now = clock.instant();
        Question q = new Question();
        q.setId(UUID.randomUUID());
        q.setBankId(b.getId());
        q.setNumber(b.getNextNumber());
        b.setNextNumber(b.getNextNumber() + 1);
        q.setVersion(1);
        q.setNextOption(1);
        apply(q, d, guideNote);
        q.setStatus(b.isReviewRequired() ? Question.Status.AWAITING_REVIEW : Question.Status.APPROVED);
        q.setAuthorId(authorId);
        q.setAuthorName(authorName);
        q.setCreatedAt(now);
        q.setUpdatedAt(now);
        questions.save(q);
        return q;
    }

    /** Copies the draft in; options keep their ids when the text is the same option, new ones get the next id. */
    static void apply(Question q, QuestionRules.Draft d, String guideNote) {
        q.setType(Question.Type.valueOf(d.type()));
        q.setText(d.text().trim());
        q.setNormText(QuestionRules.norm(d.text()));
        q.setTopicId(d.topicId());
        q.setDifficulty(Question.Difficulty.valueOf(d.difficulty()));
        q.setMarks(d.marks() == null ? 1 : d.marks());
        if ("THEORY".equals(d.type())) {
            q.setOptions(null);
            q.setMarkingGuide(d.guide() == null || d.guide().isEmpty() ? null : JsonText.write(d.guide()));
            q.setGuideNote(guideNote == null || guideNote.isBlank() ? null : guideNote.trim());
        } else {
            List<Option> before = JsonText.list(q.getOptions(), Option.class);
            Set<String> known = new HashSet<>();
            for (Option o : before) known.add(o.id());
            List<Option> out = new ArrayList<>();
            int next = Math.max(1, q.getNextOption());
            Set<String> used = new HashSet<>();
            for (Option o : d.options()) {
                String id = o.id() != null && known.contains(o.id()) && !used.contains(o.id()) ? o.id() : null;
                if (id == null) {
                    for (Option b : before) if (!used.contains(b.id()) && b.text().equalsIgnoreCase(o.text().trim())) { id = b.id(); break; }
                }
                if (id == null) id = "o" + next++;
                used.add(id);
                out.add(new Option(id, o.text().trim(), o.correct()));
            }
            q.setNextOption(next);
            q.setOptions(JsonText.write(out));
            q.setMarkingGuide(null);
            q.setGuideNote(null);
        }
    }

    public QuestionView update(CurrentUser cu, UUID bankId, UUID qid, QuestionIn in) {
        Ctx c = ctx(cu, bankId);
        Level l = access.contribute(cu, c.course());
        requireOpen(c.bank());
        Question q = find(bankId, qid);
        if (q.getStatus() == Question.Status.RETIRED) throw new ApiException(HttpStatus.CONFLICT, "retired", "This question is retired. Add a new one instead.");
        if (l == Level.LECTURE && !cu.userId().equals(q.getAuthorId())) throw new ApiException(HttpStatus.FORBIDDEN, "not_your_question",
                "You can change only the questions you wrote. Ask the exam officer to change this one.");
        QuestionRules.Draft d = draft(in);
        Map<String, String> f = QuestionRules.check(d, d.topicId() != null && topicNames(bankId).containsKey(d.topicId()));
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            apply(q, d, in.guideNote());
            q.setVersion(q.getVersion() + 1);
            q.setUpdatedAt(clock.instant());
            Bank b = c.bank();
            if (b.isReviewRequired()) {
                q.setStatus(Question.Status.AWAITING_REVIEW);
                q.setReviewComment(null);
            } else {
                q.setStatus(Question.Status.APPROVED);
            }
            questions.save(q);
            touch(b, actor.name());
            banks.save(b);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTION_CHANGED", "question", q.getId(),
                    "Changed question " + q.getNumber() + " in the " + b.getCourseCode() + " bank (version " + q.getVersion() + ")", null, null));
        });
        return qview(c, q, cu, "Question " + q.getNumber() + " saved" + (q.getStatus() == Question.Status.AWAITING_REVIEW ? " · awaiting review" : ""));
    }

    public void delete(CurrentUser cu, UUID bankId, UUID qid) {
        Ctx c = ctx(cu, bankId);
        Level l = access.contribute(cu, c.course());
        requireOpen(c.bank());
        Question q = find(bankId, qid);
        if (l == Level.LECTURE && !cu.userId().equals(q.getAuthorId())) throw new ApiException(HttpStatus.FORBIDDEN, "not_your_question",
                "You can remove only the questions you wrote.");
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            if (q.getUsedInExams() > 0) {
                q.setStatus(Question.Status.RETIRED);
                q.setUpdatedAt(clock.instant());
                questions.save(q);
            } else {
                questions.delete(q);
            }
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTION_RETIRED", "question", q.getId(),
                    (q.getUsedInExams() > 0 ? "Retired" : "Removed") + " question " + q.getNumber() + " from the " + c.bank().getCourseCode() + " bank", null, null));
        });
    }

    // ---- review (XO-03c)

    public ReviewResult approve(CurrentUser cu, UUID bankId, UUID qid) {
        Ctx c = ctx(cu, bankId);
        access.manage(cu, c.course());
        requireOpen(c.bank());
        Question q = find(bankId, qid);
        if (q.getStatus() == Question.Status.RETIRED) throw new ApiException(HttpStatus.CONFLICT, "retired", "This question is retired.");
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            q.setStatus(Question.Status.APPROVED);
            q.setReviewComment(null);
            q.setReviewedByName(actor.name());
            q.setReviewedAt(clock.instant());
            questions.save(q);
            touch(c.bank(), actor.name());
            banks.save(c.bank());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTION_APPROVED", "question", q.getId(),
                    "Approved question " + q.getNumber() + " in the " + c.bank().getCourseCode() + " bank", null, null));
        });
        return new ReviewResult(qview(c, q, cu, "Question " + q.getNumber() + " approved"), next(bankId, q.getNumber()));
    }

    NextRef next(UUID bankId, int after) {
        List<Question> waiting = questions.forBank(bankId).stream().filter(x -> x.getStatus() == Question.Status.AWAITING_REVIEW).toList();
        return waiting.stream().filter(x -> x.getNumber() > after).findFirst().or(() -> waiting.stream().findFirst())
                .map(x -> new NextRef(x.getId(), x.getNumber())).orElse(null);
    }

    public ReviewResult giveBack(CurrentUser cu, UUID bankId, UUID qid, ReturnIn in) {
        Ctx c = ctx(cu, bankId);
        access.manage(cu, c.course());
        requireOpen(c.bank());
        String comment = in == null || in.comment() == null ? "" : in.comment().trim();
        if (comment.length() < 5 || comment.length() > 1000) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Say what should change.", Map.of("comment", "Say what should change (5 to 1,000 characters)."));
        Question q = find(bankId, qid);
        if (q.getStatus() == Question.Status.RETIRED) throw new ApiException(HttpStatus.CONFLICT, "retired", "This question is retired.");
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            q.setStatus(Question.Status.RETURNED);
            q.setReviewComment(comment);
            q.setReviewedByName(actor.name());
            q.setReviewedAt(clock.instant());
            questions.save(q);
            touch(c.bank(), actor.name());
            banks.save(c.bank());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTION_RETURNED", "question", q.getId(),
                    "Returned question " + q.getNumber() + " in the " + c.bank().getCourseCode() + " bank: " + comment, null, null));
        });
        if (!q.getAuthorId().equals(cu.userId())) {
            String excerpt = q.getText().length() > 80 ? q.getText().substring(0, 77) + "…" : q.getText();
            notifier.toStaff(q.getAuthorId(), "exam.question_returned", Map.of("courseCode", c.bank().getCourseCode(), "number", q.getNumber(),
                    "excerpt", excerpt, "comment", comment, "reviewer", actor.name()), Notifier.bankLink(bankId) + "/questions/" + q.getId());
        }
        return new ReviewResult(qview(c, q, cu, "Question " + q.getNumber() + " returned to " + q.getAuthorName()), next(bankId, q.getNumber()));
    }

    public BulkApproveResult approveMany(CurrentUser cu, UUID bankId, BulkApproveIn in) {
        Ctx c = ctx(cu, bankId);
        access.manage(cu, c.course());
        requireOpen(c.bank());
        boolean all = in != null && Boolean.TRUE.equals(in.all());
        Set<UUID> ids = in == null || in.ids() == null ? Set.of() : new HashSet<>(in.ids());
        if (!all && ids.isEmpty()) throw ApiException.badRequest("invalid", "Choose the questions to approve.");
        AuditService.Actor actor = access.actor(cu);
        Integer n = tx.execute(s -> {
            int k = 0;
            Instant now = clock.instant();
            for (Question q : questions.forBank(bankId)) {
                if (q.getStatus() != Question.Status.AWAITING_REVIEW) continue;
                if (!all && !ids.contains(q.getId())) continue;
                q.setStatus(Question.Status.APPROVED);
                q.setReviewComment(null);
                q.setReviewedByName(actor.name());
                q.setReviewedAt(now);
                questions.save(q);
                k++;
            }
            if (k > 0) {
                touch(c.bank(), actor.name());
                banks.save(c.bank());
            }
            if (k > 0) audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_QUESTIONS_APPROVED", "bank", bankId,
                    "Approved " + Labels.plural(k, "question", "questions") + " in the " + c.bank().getCourseCode() + " bank", null, Map.of("count", k)));
            return k;
        });
        int k = n == null ? 0 : n;
        return new BulkApproveResult(k, Labels.plural(k, "question", "questions") + " approved");
    }
}
