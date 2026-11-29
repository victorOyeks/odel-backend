package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.BankDtos.Counts3;
import com.odel.exam.dto.BankDtos.UploadIn;
import com.odel.exam.dto.BankDtos.UploadLink;
import com.odel.exam.dto.ExamDtos.*;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.dto.PeerDtos.SemesterItem;
import com.odel.exam.dto.PeerDtos.TaughtCourse;
import com.odel.exam.entity.*;
import com.odel.exam.repository.*;
import com.odel.exam.service.AccessService.Level;
import com.odel.exam.service.Model.PaperItem;
import com.odel.exam.service.Model.Rule;
import com.odel.exam.service.PaperDrawer.Drawable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Exams (XO-05c … XO-06): create, set up the draw or the paper, check, preview, publish and unpublish, the question paper. */
@Service
public class ExamSetupService {
    static final Set<String> OBJECTIVE_TYPES = Set.of("SINGLE", "MULTIPLE", "TRUE_FALSE");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ExamRepository exams;
    private final BankRepository banks;
    private final BankTopicRepository topics;
    private final QuestionRepository questions;
    private final PoolRepository pool;
    private final PaperRepository papers;
    private final SubmissionRepository submissions;
    private final PaperService paperService;
    private final Directory directory;
    private final AccessService access;
    private final AuditService audit;
    private final Notifier notifier;
    private final StorageService storage;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ExamSetupService(ExamRepository exams, BankRepository banks, BankTopicRepository topics, QuestionRepository questions, PoolRepository pool,
                            PaperRepository papers, SubmissionRepository submissions, PaperService paperService, Directory directory, AccessService access,
                            AuditService audit, Notifier notifier, StorageService storage, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.exams = exams;
        this.banks = banks;
        this.topics = topics;
        this.questions = questions;
        this.pool = pool;
        this.papers = papers;
        this.submissions = submissions;
        this.paperService = paperService;
        this.directory = directory;
        this.access = access;
        this.audit = audit;
        this.notifier = notifier;
        this.storage = storage;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    /** An exam with its course and the caller's level on it. */
    public record Ctx(Exam exam, TaughtCourse course, Level level, boolean admin) {}

    public Exam find(UUID id) {
        return exams.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam."));
    }

    public Ctx ctx(CurrentUser cu, UUID id) {
        Exam e = find(id);
        TaughtCourse t = directory.course(e.getSessionId(), e.getCourseId());
        return new Ctx(e, t, access.level(cu, t), cu.activeRole() == Role.ODEL_ADMIN);
    }

    int candidates(Exam e) {
        try {
            return directory.classList(e.getCourseId(), e.getSemesterId()).size();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    // ---- XO-05c / LX-05

    public ExamList list(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        Map<UUID, TaughtCourse> taught = directory.courses(sem).stream().collect(Collectors.toMap(t -> t.course().id(), Function.identity(), (a, b) -> a));
        Map<UUID, Exam> byCourse = new HashMap<>();
        List<ExamRow> rows = new ArrayList<>();
        Map<UUID, long[]> theory = theoryCounts(sem.id());
        Map<UUID, Long> results = resultCounts(sem.id());
        for (Exam e : exams.forSemester(sem.id())) {
            byCourse.put(e.getCourseId(), e);
            TaughtCourse t = taught.get(e.getCourseId());
            if (t == null) t = directory.taught(sem.sessionId()).stream().filter(x -> x.course().id().equals(e.getCourseId())).findFirst().orElse(null);
            if (t == null || !access.sees(cu, t)) continue;
            rows.add(row(e, t, theory.get(e.getId()), results.getOrDefault(e.getId(), 0L)));
        }
        Set<UUID> withBank = banks.all().stream().map(Bank::getCourseId).collect(Collectors.toSet());
        List<CourseOption> courses = new ArrayList<>();
        for (TaughtCourse t : taught.values()) {
            if (!access.sees(cu, t) || byCourse.containsKey(t.course().id())) continue;
            courses.add(new CourseOption(t.course().id(), t.course().code(), t.course().title(), false, withBank.contains(t.course().id())));
        }
        courses.sort(Comparator.comparing(CourseOption::code));
        return new ExamList(new SemesterRef(sem.id(), Directory.semesterLabel(sem)), rows, courses);
    }

    Map<UUID, long[]> theoryCounts(UUID semesterId) {
        Map<UUID, long[]> out = new HashMap<>();
        jdbc.query("""
                select a.exam_id, count(*), count(a.marks) from theory_answers a join exams e on e.id = a.exam_id
                where a.tenant_id = ? and e.semester_id = ? group by a.exam_id""",
                rs -> { out.put(rs.getObject(1, UUID.class), new long[]{rs.getLong(2), rs.getLong(3)}); }, TenantContext.require(), semesterId);
        return out;
    }

    Map<UUID, Long> resultCounts(UUID semesterId) {
        Map<UUID, Long> out = new HashMap<>();
        jdbc.query("select exam_id, count(*) from results where tenant_id = ? and semester_id = ? group by exam_id",
                rs -> { out.put(rs.getObject(1, UUID.class), rs.getLong(2)); }, TenantContext.require(), semesterId);
        return out;
    }

    ExamRow row(Exam e, TaughtCourse t, long[] theory, long results) {
        boolean cbt = e.getMode() == Exam.Mode.CBT;
        List<Rule> rules = PaperService.rules(e);
        int obj = rules.stream().mapToInt(Rule::total).sum();
        int th = PaperService.theoryIds(e).size();
        String questionsLabel = !cbt ? "Paper · " + Labels.marks(e.getTotalMarks()) + " marks" : obj == 0 && th == 0 ? "—" : obj + (th > 0 ? " + " + th + " theory" : "");
        String marking = null, action;
        if (e.getStatus() == Exam.Status.MARKED) marking = "Marked";
        else if (cbt && theory != null && theory[1] < theory[0]) marking = "Theory to mark";
        else if (!cbt && e.getStatus() != Exam.Status.DRAFT && results == 0) marking = "Scores not in";
        if (e.getStatus() == Exam.Status.DRAFT) action = "SET_UP";
        else if (e.getStatus() == Exam.Status.MARKED) action = "VIEW";
        else action = cbt ? (th > 0 ? "MARK_THEORY" : "VIEW") : "UPLOAD_SCORES";
        String lecturer = t.lecturerId() == null ? null : directoryName(t.lecturerId());
        return new ExamRow(e.getId(), new CourseView(e.getCourseId(), e.getCourseCode(), e.getCourseTitle()), e.getMode().name(), modeLabel(e.getMode()),
                questionsLabel, e.getDurationMinutes(), Labels.duration(e.getDurationMinutes()), candidates(e), e.getCreatedByName(), lecturer,
                e.getStatus().name(), statusLabel(e.getStatus()), e.getScoresDueOn(), Labels.day(e.getScoresDueOn()), new MarkingLabel(marking), action);
    }

    private final Map<UUID, String> names = new java.util.concurrent.ConcurrentHashMap<>();

    String directoryName(UUID userId) {
        return names.computeIfAbsent(userId, id -> Optional.ofNullable(access.actorName(id)).orElse(""));
    }

    static String modeLabel(Exam.Mode m) {
        return m == Exam.Mode.CBT ? "CBT at centres" : "Paper at centres";
    }

    static String statusLabel(Exam.Status s) {
        return switch (s) {
            case DRAFT -> "Draft";
            case PUBLISHED -> "Published";
            case MARKING -> "Marking";
            case MARKED -> "Marked";
        };
    }

    // ---- XO-05d

    public ExamView create(CurrentUser cu, ExamIn in) {
        Map<String, String> f = new LinkedHashMap<>();
        if (in.courseId() == null) f.put("courseId", "Choose the course.");
        String mode = in.mode() == null ? "" : in.mode().trim().toUpperCase(Locale.ROOT);
        if (!mode.equals("CBT") && !mode.equals("PAPER")) f.put("mode", "Choose CBT at centres or Paper at centres. Online from home comes later.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        SemesterItem sem = directory.require(in.semesterId());
        TaughtCourse t = directory.course(sem.sessionId(), in.courseId());
        access.manage(cu, t);
        if (t.course().semester() != sem.number()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                t.course().code() + " is not taught in " + Directory.semesterLabel(sem) + ".", Map.of("courseId", "Choose a course of this semester."));
        if (exams.forCourse(t.course().id(), sem.id()).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "exam_exists",
                t.course().code() + " already has an exam this semester. Open it from Exams.");
        Bank bank = banks.findByCourse(t.course().id()).orElse(null);
        if (mode.equals("CBT") && bank == null) throw new ApiException(HttpStatus.CONFLICT, "no_bank",
                t.course().code() + " has no question bank yet. Create it in Question banks first.");
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        Exam e = new Exam();
        e.setId(UUID.randomUUID());
        e.setCourseId(t.course().id());
        e.setCourseCode(t.course().code());
        e.setCourseTitle(t.course().title());
        e.setSemesterId(sem.id());
        e.setSessionId(sem.sessionId());
        e.setSemesterLabel(Directory.semesterLabel(sem));
        e.setMode(Exam.Mode.valueOf(mode));
        e.setStatus(Exam.Status.DRAFT);
        e.setTitle(sem.number() == 1 ? "First-semester exam" : sem.number() == 2 ? "Second-semester exam" : "Semester exam");
        e.setDurationMinutes(mode.equals("CBT") ? 90 : 120);
        e.setShuffleQuestions(true);
        e.setShuffleOptions(true);
        e.setRules("[]");
        e.setTheoryIds("[]");
        e.setTheoryAnswerCount(0);
        e.setTotalMarks(mode.equals("CBT") ? 0 : 70);
        e.setSeed(RANDOM.nextLong());
        e.setPaperVersion(0);
        e.setBankId(bank == null ? null : bank.getId());
        e.setCreatedBy(cu.userId());
        e.setCreatedByName(actor.name());
        e.setCreatedAt(now);
        e.setUpdatedAt(now);
        tx.executeWithoutResult(s -> {
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_CREATED", "exam", e.getId(),
                    "Created the " + e.getCourseCode() + " exam (" + modeLabel(e.getMode()) + ") for " + e.getSemesterLabel(), null, null));
        });
        return view(new Ctx(e, t, access.level(cu, t), cu.activeRole() == Role.ODEL_ADMIN), "Exam created");
    }

    public ExamView get(CurrentUser cu, UUID id) {
        return view(ctx(cu, id), null);
    }

    // ---- the set-up view

    record Analysis(List<RuleView> rules, List<TopicOption> otherTopics, TheoryView theory, Totals totals, Check check) {}

    Analysis analyse(Exam e) {
        List<Problem> problems = new ArrayList<>();
        if (e.getMode() == Exam.Mode.PAPER) {
            if (e.getPaperFileKey() == null) problems.add(new Problem("paper_missing", null, null, null, null, null, null, "Upload the question paper (PDF)."));
            if (e.getPrintAt() == null) problems.add(new Problem("print_time", null, null, null, null, null, null, "Set the print date and time."));
            double tm = e.getTotalMarks();
            return new Analysis(List.of(), List.of(), new TheoryView(List.of(), 0, null), new Totals(0, 0, 0, 0, 0, tm, Labels.marks(tm) + " marks"),
                    new Check(problems.isEmpty(), problems));
        }
        List<PoolQuestion> list = paperService.poolFor(e);
        List<Drawable> d = PaperService.drawables(list);
        Map<UUID, String> topicNames = e.getBankId() == null ? Map.of()
                : topics.forBank(e.getBankId()).stream().collect(Collectors.toMap(BankTopic::getId, BankTopic::getName, (a, b) -> a, LinkedHashMap::new));
        List<Rule> rules = PaperService.rules(e);
        List<RuleView> rv = new ArrayList<>();
        int objective = 0;
        double objectiveMarks = 0;
        Set<UUID> used = new HashSet<>();
        for (Rule r : rules) {
            used.add(r.topicId());
            String name = topicNames.getOrDefault(r.topicId(), "(removed topic)");
            if (!topicNames.containsKey(r.topicId())) problems.add(new Problem("unknown_topic", r.topicId(), name, r.type(), null, null, null,
                    "A topic in the rules is no longer in the bank. Remove it from Section A."));
            int[] wanted = {r.easy(), r.medium(), r.hard()};
            long[] in = new long[3];
            Map<String, Integer> shortBy = new LinkedHashMap<>();
            double cellMarks = 0;
            for (int i = 0; i < 3; i++) {
                String diff = PaperDrawer.DIFFICULTIES.get(i);
                List<Drawable> c = PaperDrawer.candidates(d, r.topicId(), r.type(), diff);
                in[i] = c.size();
                if (wanted[i] > c.size()) {
                    shortBy.put(diff.toLowerCase(Locale.ROOT), wanted[i] - c.size());
                    problems.add(new Problem("too_few", r.topicId(), name, r.type(), diff, wanted[i], c.size(),
                            "The bank has only " + c.size() + " " + diff.toLowerCase(Locale.ROOT) + " " + name + (r.type() == null ? "" : " " + typeWord(r.type()))
                                    + " questions; lower the count or add questions."));
                }
                double m = c.isEmpty() ? 1 : c.get(0).marks();
                if (wanted[i] > 0 && c.stream().map(Drawable::marks).distinct().count() > 1) {
                    problems.add(new Problem("uneven_marks", r.topicId(), name, r.type(), diff, null, null,
                            "The " + diff.toLowerCase(Locale.ROOT) + " " + name + " questions carry different marks, so papers would not total the same. Give them the same marks in the bank."));
                }
                cellMarks += wanted[i] * m;
                objective += wanted[i];
            }
            objectiveMarks += cellMarks;
            rv.add(new RuleView(r.topicId(), name, r.type(), r.easy(), r.medium(), r.hard(), new Counts3(in[0], in[1], in[2]), shortBy, cellMarks));
        }
        List<TopicOption> others = new ArrayList<>();
        for (var en : topicNames.entrySet()) {
            if (used.contains(en.getKey())) continue;
            long n = d.stream().filter(x -> x.objective() && x.topicId().equals(en.getKey())).count();
            others.add(new TopicOption(en.getKey(), en.getValue(), n));
        }
        Map<UUID, PoolQuestion> byId = new HashMap<>();
        for (PoolQuestion p : list) byId.put(p.getQuestionId(), p);
        List<TheoryQuestion> tq = new ArrayList<>();
        for (UUID id : PaperService.theoryIds(e)) {
            PoolQuestion p = byId.get(id);
            if (p == null || !"THEORY".equals(p.getType())) {
                problems.add(new Problem("theory_missing", null, null, "THEORY", null, null, null,
                        "A chosen theory question is no longer approved in the bank. Choose the theory questions again."));
                continue;
            }
            tq.add(new TheoryQuestion(p.getQuestionId(), p.getNumber(), p.getText().length() > 120 ? p.getText().substring(0, 117) + "…" : p.getText(),
                    p.getTopicName(), p.getMarks()));
        }
        int answer = Math.min(e.getTheoryAnswerCount(), tq.size());
        if (tq.stream().map(TheoryQuestion::marks).distinct().count() > 1 && answer < tq.size()) {
            problems.add(new Problem("uneven_marks", null, null, "THEORY", null, null, null,
                    "The theory questions carry different marks, so papers would not total the same. Choose questions with the same marks."));
        }
        double theoryMarks = tq.stream().map(TheoryQuestion::marks).sorted(Comparator.reverseOrder()).limit(answer).mapToDouble(Double::doubleValue).sum();
        String tl = tq.isEmpty() ? null : tq.size() + " shown, answer " + answer
                + (tq.stream().map(TheoryQuestion::marks).distinct().count() == 1 ? " (" + Labels.marks(tq.get(0).marks()) + " marks each)" : "");
        if (objective == 0 && tq.isEmpty()) problems.add(new Problem("no_questions", null, null, null, null, null, null,
                "Add at least one topic to Section A, or choose theory questions."));
        double total = objectiveMarks + theoryMarks;
        String label = objective + " per student" + (tq.isEmpty() ? "" : " + " + answer + " of " + tq.size() + " theory") + " · " + Labels.marks(total) + " marks";
        return new Analysis(rv, others, new TheoryView(tq, answer, tl), new Totals(objective, objectiveMarks, tq.size(), answer, theoryMarks, total, label),
                new Check(problems.isEmpty(), problems));
    }

    static String typeWord(String type) {
        return switch (type) {
            case "SINGLE" -> "single-answer";
            case "MULTIPLE" -> "several-answers";
            case "TRUE_FALSE" -> "true/false";
            default -> type.toLowerCase(Locale.ROOT);
        };
    }

    ExamView view(Ctx c, String message) {
        Exam e = c.exam();
        Analysis a = analyse(e);
        int candidates = candidates(e);
        BankRef bank = null;
        if (e.getBankId() != null) {
            Bank b = banks.findInTenant(e.getBankId()).orElse(null);
            if (b != null) bank = new BankRef(b.getId(), b.getStatus().name(), b.getVersion(), b.getStatus() == Bank.Status.LOCKED ? "Locked for exam" : "Open");
        }
        PaperFile pf = e.getMode() == Exam.Mode.PAPER && (e.getPaperFileKey() != null || e.getPrintAt() != null)
                ? new PaperFile(e.getPaperFileName(), e.getPaperSize(), e.getPaperUploadedAt(), e.getPaperUploadedByName(), e.getPrintAt(), Labels.at(e.getPrintAt()))
                : null;
        long drawn = papers.countForExam(e.getId()), subs = submissions.countForExam(e.getId());
        boolean manage = c.level() == Level.MANAGE, draft = e.getStatus() == Exam.Status.DRAFT;
        boolean lecturerOrAdmin = c.level() == Level.LECTURE || c.admin();
        ExamCan can = new ExamCan(manage && draft, manage && draft && a.check().ok(), manage && !draft && drawn == 0 && subs == 0,
                lecturerOrAdmin && e.getMode() == Exam.Mode.CBT && !draft, lecturerOrAdmin && e.getMode() == Exam.Mode.PAPER && !draft);
        double total = e.getMode() == Exam.Mode.CBT ? (draft ? a.totals().totalMarks() : e.getTotalMarks()) : e.getTotalMarks();
        String subtitle = e.getTitle() + " · " + e.getSemesterLabel().replace(" · 1st semester", "").replace(" · 2nd semester", "") + " · "
                + Labels.plural(candidates, "candidate", "candidates");
        return new ExamView(e.getId(), new CourseView(e.getCourseId(), e.getCourseCode(), e.getCourseTitle()), new SemesterRef(e.getSemesterId(), e.getSemesterLabel()),
                e.getMode().name(), e.getStatus().name(), statusLabel(e.getStatus()), e.getTitle(), subtitle, candidates, e.getDurationMinutes(),
                e.isShuffleQuestions(), e.isShuffleOptions(), e.getInstructions(), bank, a.rules(), a.otherTopics(), a.theory(), a.totals(), a.check(), pf,
                total, e.getScoresDueOn(), e.getPaperVersion(), e.getPublishedAt(), e.getPublishedByName(), e.getCreatedByName(), drawn, subs, can, message);
    }

    // ---- XO-05 / XO-05e / XO-05f / XO-05g

    public ExamView update(CurrentUser cu, UUID id, SetupIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() != Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "published", "Unpublish the exam first.");
        Map<String, String> f = new LinkedHashMap<>();
        String title = in.title() == null ? e.getTitle() : in.title().trim();
        if (title.isEmpty() || title.length() > 120) f.put("title", "Give the exam a title (up to 120 characters).");
        int duration = in.durationMinutes() == null ? e.getDurationMinutes() : in.durationMinutes();
        if (duration < 10 || duration > 360) f.put("durationMinutes", "The exam lasts 10 minutes to 6 hours.");
        String instructions = in.instructions() == null ? e.getInstructions() : in.instructions().trim();
        if (instructions != null && instructions.length() > 2000) f.put("instructions", "Keep the instructions under 2,000 characters.");
        List<Rule> rules = PaperService.rules(e);
        List<UUID> theory = PaperService.theoryIds(e);
        int answerCount = e.getTheoryAnswerCount();
        if (e.getMode() == Exam.Mode.CBT) {
            Map<UUID, String> topicNames = topics.forBank(e.getBankId()).stream().collect(Collectors.toMap(BankTopic::getId, BankTopic::getName));
            if (in.rules() != null) {
                rules = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                Map<UUID, Set<String>> typesByTopic = new HashMap<>();
                int total = 0;
                for (RuleIn r : in.rules()) {
                    if (r.topicId() == null || !topicNames.containsKey(r.topicId())) {
                        f.put("rules", "Choose topics from the " + e.getCourseCode() + " bank.");
                        break;
                    }
                    String type = r.type() == null || r.type().isBlank() ? null : r.type().trim().toUpperCase(Locale.ROOT);
                    if (type != null && !OBJECTIVE_TYPES.contains(type)) {
                        f.put("rules", "A rule's type is single, multiple or true/false (or any objective).");
                        break;
                    }
                    int ea = nz(r.easy()), me = nz(r.medium()), ha = nz(r.hard());
                    if (ea < 0 || me < 0 || ha < 0 || ea > 200 || me > 200 || ha > 200) {
                        f.put("rules", "Counts are 0 to 200.");
                        break;
                    }
                    if (!seen.add(r.topicId() + "|" + type)) {
                        f.put("rules", topicNames.get(r.topicId()) + " is in Section A twice. Keep one row per topic.");
                        break;
                    }
                    Set<String> ts = typesByTopic.computeIfAbsent(r.topicId(), k -> new HashSet<>());
                    ts.add(type == null ? "ANY" : type);
                    if (ts.contains("ANY") && ts.size() > 1) {
                        f.put("rules", topicNames.get(r.topicId()) + " has a rule for any type and one for a single type. Use one or the other.");
                        break;
                    }
                    total += ea + me + ha;
                    rules.add(new Rule(r.topicId(), type, ea, me, ha));
                }
                if (total > 200) f.put("rules", "At most 200 objective questions per student.");
            }
            if (in.theory() != null) {
                theory = in.theory().questionIds() == null ? List.of() : in.theory().questionIds().stream().distinct().toList();
                if (theory.size() > 10) f.put("theory", "Choose at most 10 theory questions.");
                Map<UUID, Question> found = questions.inTenant(theory).stream().collect(Collectors.toMap(Question::getId, Function.identity()));
                for (UUID q : theory) {
                    Question x = found.get(q);
                    if (x == null || !x.getBankId().equals(e.getBankId()) || x.getType() != Question.Type.THEORY || x.getStatus() != Question.Status.APPROVED) {
                        f.put("theory", "Choose approved theory questions from the " + e.getCourseCode() + " bank.");
                        break;
                    }
                }
                answerCount = in.theory().answerCount() == null ? theory.size() : in.theory().answerCount();
                if (theory.isEmpty()) answerCount = 0;
                else if (answerCount < 1 || answerCount > theory.size()) f.put("theory.answerCount", "Students answer 1 to " + theory.size() + " of them.");
            }
        } else {
            if (in.totalMarks() != null && (in.totalMarks() < 1 || in.totalMarks() > 100)) f.put("totalMarks", "Total marks are 1 to 100.");
            if (in.printAt() != null && in.printAt().isBefore(clock.instant().minus(Duration.ofMinutes(5)))) f.put("printAt", "Choose a print time from now.");
        }
        if (in.scoresDueOn() != null && in.scoresDueOn().isBefore(Labels.today(clock))) f.put("scoresDueOn", "Choose a date from today.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        AuditService.Actor actor = access.actor(cu);
        List<Rule> finalRules = rules;
        List<UUID> finalTheory = theory;
        int finalAnswer = answerCount;
        tx.executeWithoutResult(s -> {
            e.setTitle(title);
            e.setDurationMinutes(duration);
            if (in.shuffleQuestions() != null) e.setShuffleQuestions(in.shuffleQuestions());
            if (in.shuffleOptions() != null) e.setShuffleOptions(in.shuffleOptions());
            e.setInstructions(instructions == null || instructions.isBlank() ? null : instructions);
            e.setRules(JsonText.write(finalRules));
            e.setTheoryIds(JsonText.write(finalTheory));
            e.setTheoryAnswerCount(finalAnswer);
            if (e.getMode() == Exam.Mode.PAPER) {
                if (in.totalMarks() != null) e.setTotalMarks(in.totalMarks());
                if (in.printAt() != null) e.setPrintAt(in.printAt());
            }
            if (in.scoresDueOn() != null) e.setScoresDueOn(in.scoresDueOn());
            e.setUpdatedAt(clock.instant());
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_CHANGED", "exam", e.getId(),
                    "Changed the " + e.getCourseCode() + " exam set-up", null, null));
        });
        return view(c, "Saved");
    }

    static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ---- XO-06

    public PaperView preview(CurrentUser cu, UUID id, int sample) {
        Ctx c = ctx(cu, id);
        if (c.level() == Level.LECTURE) throw AccessService.readOnly();
        Exam e = c.exam();
        if (e.getMode() != Exam.Mode.CBT) throw new ApiException(HttpStatus.CONFLICT, "not_cbt", "A paper exam has no drawn paper to preview. Open the question paper instead.");
        List<CourseStudent> list = new ArrayList<>(safeClassList(e));
        list.sort(Comparator.comparing(CourseStudent::matricNumber, Comparator.nullsLast(Comparator.naturalOrder())));
        int of = Math.max(list.size(), 1);
        int k = Math.max(1, sample);
        String key = k <= list.size() ? PaperService.key(list.get(k - 1).studentId(), 0) : "sample-" + k;
        List<PoolQuestion> pq = paperService.poolFor(e);
        List<PaperItem> items = PaperService.draw(e, pq, key);
        Map<UUID, PoolQuestion> byId = new HashMap<>();
        for (PoolQuestion p : pq) byId.put(p.getQuestionId(), p);
        List<PaperQuestion> qs = PaperService.render(items, byId, true);
        double total = qs.stream().filter(q -> "A".equals(q.section())).mapToDouble(PaperQuestion::marks).sum()
                + qs.stream().filter(q -> "B".equals(q.section())).map(PaperQuestion::marks).sorted(Comparator.reverseOrder())
                .limit(e.getTheoryAnswerCount()).mapToDouble(Double::doubleValue).sum();
        return new PaperView(null, e.getId(), null, k, of, "Sample paper " + k + " of " + of, null, e.getPaperVersion(),
                PaperService.checksum(PaperService.render(items, byId, false)), e.getDurationMinutes(), total, PaperService.sections(e, items), qs);
    }

    List<CourseStudent> safeClassList(Exam e) {
        try {
            return directory.classList(e.getCourseId(), e.getSemesterId());
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    // ---- publish

    public ExamView publish(CurrentUser cu, UUID id) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() != Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "published", "The exam is already published.");
        Analysis a = analyse(e);
        if (!a.check().ok()) {
            Problem first = a.check().problems().get(0);
            String code = switch (first.code()) {
                case "too_few" -> "too_few_questions";
                case "uneven_marks" -> "uneven_marks";
                case "no_questions" -> "no_questions";
                case "paper_missing", "print_time" -> "paper_missing";
                default -> "not_ready";
            };
            throw new ApiException(HttpStatus.CONFLICT, code, first.message(), null, Map.of("problems", a.check().problems()));
        }
        Bank bank = e.getBankId() == null ? null : banks.findInTenant(e.getBankId()).orElse(null);
        if (e.getMode() == Exam.Mode.CBT && (bank == null || bank.getStatus() != Bank.Status.LOCKED)) {
            throw new ApiException(HttpStatus.CONFLICT, "bank_not_locked", "Lock the " + e.getCourseCode() + " bank first, so its questions cannot change before the exam.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            if (e.getMode() == Exam.Mode.CBT) {
                pool.deleteForExam(e.getId());
                Set<UUID> ruleTopics = PaperService.rules(e).stream().map(Rule::topicId).collect(Collectors.toSet());
                Set<UUID> theory = new HashSet<>(PaperService.theoryIds(e));
                List<UUID> usedIds = new ArrayList<>();
                for (PoolQuestion p : paperService.live(e)) {
                    boolean keep = "THEORY".equals(p.getType()) ? theory.contains(p.getQuestionId()) : ruleTopics.contains(p.getTopicId());
                    if (!keep) continue;
                    pool.save(p);
                    usedIds.add(p.getQuestionId());
                }
                for (Question q : questions.inTenant(usedIds)) {
                    q.setUsedInExams(q.getUsedInExams() + 1);
                    questions.save(q);
                }
                e.setTotalMarks(a.totals().totalMarks());
                e.setBankVersion(bank.getVersion());
            }
            e.setPaperVersion(e.getPaperVersion() + 1);
            e.setStatus(Exam.Status.PUBLISHED);
            e.setPublishedAt(clock.instant());
            e.setPublishedByName(actor.name());
            e.setUpdatedAt(clock.instant());
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_PUBLISHED", "exam", e.getId(),
                    "Published the " + e.getCourseCode() + " exam (" + modeLabel(e.getMode()) + ", " + a.totals().label() + ")", null,
                    Map.of("paperVersion", e.getPaperVersion(), "totalMarks", e.getTotalMarks())));
        });
        paperService.forget(e.getId());
        if (e.getMode() == Exam.Mode.PAPER && c.course().lecturerId() != null) {
            notifier.toStaff(c.course().lecturerId(), "exam.scores_due", scoresDueVars(e, candidates(e), false), Notifier.scoresLink(e.getId()));
        }
        return view(c, e.getCourseCode() + " exam published. Schedule its sittings on the exam calendar.");
    }

    static Map<String, Object> scoresDueVars(Exam e, int candidates, boolean reminder) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", e.getCourseCode());
        v.put("courseTitle", e.getCourseTitle());
        v.put("candidates", candidates);
        v.put("maxScore", Labels.marks(e.getTotalMarks()));
        v.put("due", e.getScoresDueOn() == null ? "as soon as the scripts are marked" : "by " + Labels.day(e.getScoresDueOn()));
        v.put("reminder", reminder ? "A reminder from the exams unit. " : "");
        return v;
    }

    public ExamView unpublish(CurrentUser cu, UUID id) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() == Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "not_published", "The exam is not published.");
        if (papers.countForExam(e.getId()) > 0 || submissions.countForExam(e.getId()) > 0 || e.getStatus() != Exam.Status.PUBLISHED) {
            throw new ApiException(HttpStatus.CONFLICT, "in_use", "Candidates already have this paper. It cannot change now.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            List<UUID> ids = pool.forExam(e.getId()).stream().map(PoolQuestion::getQuestionId).toList();
            for (Question q : questions.inTenant(ids)) {
                q.setUsedInExams(Math.max(0, q.getUsedInExams() - 1));
                questions.save(q);
            }
            pool.deleteForExam(e.getId());
            e.setStatus(Exam.Status.DRAFT);
            e.setPublishedAt(null);
            e.setPublishedByName(null);
            e.setUpdatedAt(clock.instant());
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_UNPUBLISHED", "exam", e.getId(),
                    "Unpublished the " + e.getCourseCode() + " exam", null, null));
        });
        paperService.forget(e.getId());
        return view(c, "Exam unpublished");
    }

    public void delete(CurrentUser cu, UUID id) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() != Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "published", "Unpublish the exam before deleting it.");
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            pool.deleteForExam(e.getId());
            exams.delete(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_DELETED", "exam", e.getId(), "Deleted the draft " + e.getCourseCode() + " exam", null, null));
        });
    }

    // ---- question paper (XO-05e, XO-05h)

    static final long PAPER_MAX = 20L * 1024 * 1024;

    String paperPrefix(UUID examId) {
        return "exam/" + TenantContext.require() + "/exams/" + examId + "/paper";
    }

    public UploadLink paperUploadLink(CurrentUser cu, UUID id, UploadIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        requirePaperDraft(c.exam());
        return QuestionImportService.link(storage, clock, paperPrefix(id), in, Set.of("pdf"), PAPER_MAX, "the question paper as a PDF");
    }

    static void requirePaperDraft(Exam e) {
        if (e.getMode() != Exam.Mode.PAPER) throw new ApiException(HttpStatus.CONFLICT, "not_paper", "Only a paper exam has a question paper.");
        if (e.getStatus() != Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "published", "Unpublish the exam first.");
    }

    public ExamView setPaper(CurrentUser cu, UUID id, FileIn in) {
        Ctx c = ctx(cu, id);
        access.manage(cu, c.course());
        Exam e = c.exam();
        requirePaperDraft(e);
        String key = in == null || in.key() == null ? "" : in.key().trim();
        if (!key.startsWith(paperPrefix(id) + "/") || key.contains("..")) throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing", "We could not find the uploaded file. Upload it again.");
        var size = storage.size(key);
        if (size.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing", "We could not find the uploaded file. Upload it again.");
        if (size.getAsLong() > PAPER_MAX) throw new ApiException(HttpStatus.BAD_REQUEST, "file_too_large", "The PDF is over 20 MB. Make it smaller.");
        AuditService.Actor actor = access.actor(cu);
        String name = in.fileName() == null || in.fileName().isBlank() ? "question-paper.pdf" : in.fileName().trim();
        tx.executeWithoutResult(s -> {
            e.setPaperFileKey(key);
            e.setPaperFileName(name.length() > 300 ? name.substring(0, 300) : name);
            e.setPaperSize(size.getAsLong());
            e.setPaperUploadedAt(clock.instant());
            e.setPaperUploadedByName(actor.name());
            e.setUpdatedAt(clock.instant());
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_PAPER_UPLOADED", "exam", e.getId(),
                    "Uploaded the " + e.getCourseCode() + " question paper (" + e.getPaperFileName() + ")", null, null));
        });
        return view(c, "Question paper uploaded");
    }

    /** Exam officer, admin and the lecturer at any time; coordinators and invigilators from the print time. */
    public FileLink paperLink(CurrentUser cu, UUID id) {
        Exam e = find(id);
        if (e.getMode() != Exam.Mode.PAPER || e.getPaperFileKey() == null) throw new ApiException(HttpStatus.NOT_FOUND, "no_paper", "This exam has no question paper yet.");
        Role r = cu.activeRole();
        boolean centreStaff = r == Role.CENTRE_COORDINATOR || (r != null && r.name().equals("INVIGILATOR"));
        if (centreStaff) {
            if (e.getStatus() == Exam.Status.DRAFT) throw ApiException.notFound();
            if (e.getPrintAt() == null || clock.instant().isBefore(e.getPrintAt())) throw new ApiException(HttpStatus.FORBIDDEN, "sealed",
                    "The paper is sealed until " + (e.getPrintAt() == null ? "the print time is set" : Labels.at(e.getPrintAt())) + ".");
        } else {
            TaughtCourse t = directory.course(e.getSessionId(), e.getCourseId());
            access.level(cu, t);
        }
        Duration ttl = Duration.ofMinutes(10);
        return new FileLink(storage.presignGet(e.getPaperFileKey(), ttl), e.getPaperFileName(), clock.instant().plus(ttl));
    }
}
