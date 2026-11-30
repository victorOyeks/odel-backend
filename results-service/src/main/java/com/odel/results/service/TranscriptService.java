package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.features.FeatureSwitches;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.Message;
import com.odel.results.dto.PeerDtos.StudentRef;
import com.odel.results.dto.PeerDtos.TenantView;
import com.odel.results.dto.StudentDtos.StudentName;
import com.odel.results.dto.StudentDtos.Verify;
import com.odel.results.dto.TranscriptDtos.Check;
import com.odel.results.dto.TranscriptDtos.CourseLine;
import com.odel.results.dto.TranscriptDtos.Detail;
import com.odel.results.dto.TranscriptDtos.HoldIn;
import com.odel.results.dto.TranscriptDtos.Page;
import com.odel.results.dto.TranscriptDtos.RejectIn;
import com.odel.results.dto.TranscriptDtos.Request;
import com.odel.results.dto.TranscriptDtos.RequestIn;
import com.odel.results.dto.TranscriptDtos.Requests;
import com.odel.results.dto.TranscriptDtos.Row;
import com.odel.results.dto.TranscriptDtos.SemesterBlock;
import com.odel.results.dto.TranscriptDtos.Step;
import com.odel.results.dto.TranscriptDtos.StudentBrief;
import com.odel.results.entity.HistoryResult;
import com.odel.results.entity.Hold;
import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import com.odel.results.entity.Term;
import com.odel.results.entity.TranscriptRequest;
import com.odel.results.repository.HistoryResultRepository;
import com.odel.results.repository.HoldRepository;
import com.odel.results.repository.SheetRepository;
import com.odel.results.repository.TermRepository;
import com.odel.results.repository.TranscriptRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * B10 transcripts. The student asks (TR-01: official by email, courier or collection, or a student copy); a request is refused while any
 * of her results are held (a conduct case or the university's request). The Registry (or the ODeL admin) checks the full transcript
 * (RX-02), holds it with a message to the student, rejects it with a reason, or signs it: signing creates the verification code (checked
 * on the same public page as statements), emails the receiver a link to the signed PDF, and tells the student. The director and
 * management read. Payment of the fee is not taken here yet: the fee is shown and the Registry checks it (see the contract's gaps).
 */
@Service
public class TranscriptService {
    static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    static final Set<Role> ACT = EnumSet.of(Role.REGISTRY, Role.ODEL_ADMIN);
    static final Set<Role> READ = EnumSet.of(Role.REGISTRY, Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.MANAGEMENT);
    static final List<String> STATUSES = List.of("TO_CHECK", "ON_HOLD", "SIGNED", "REJECTED");

    /** The transcript's content: each semester with its courses, the final CGPA, and what it covers. */
    record Content(List<SemesterBlock> semesters, BigDecimal cgpa, String covers) {}

    private final TranscriptRepository transcripts;
    private final HoldRepository holds;
    private final TermRepository terms;
    private final SheetRepository sheets;
    private final HistoryResultRepository history;
    private final StudentResultsService studentResults;
    private final Directory directory;
    private final PeerClient peers;
    private final FeatureSwitches features;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public TranscriptService(TranscriptRepository transcripts, HoldRepository holds, TermRepository terms, SheetRepository sheets,
                             HistoryResultRepository history, StudentResultsService studentResults, Directory directory, PeerClient peers,
                             FeatureSwitches features, AuditService audit, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.transcripts = transcripts;
        this.holds = holds;
        this.terms = terms;
        this.sheets = sheets;
        this.history = history;
        this.studentResults = studentResults;
        this.directory = directory;
        this.peers = peers;
        this.features = features;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the student (TR-00 … TR-03)

    /** TR-01: a new request. Refused while her results are held, or when nothing of hers is published yet. */
    public Request request(CurrentUser cu, RequestIn in) {
        features.require(FeatureSwitches.TRANSCRIPTS, "Transcript requests");
        StudentRef student = studentResults.student(cu);
        RequestIn checked = TranscriptRules.check(in);
        requireNoHold(student.id());
        Content content = content(student);
        if (content.semesters().isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "no_results", "You have no published results yet, so there is nothing to put on a transcript.");
        }
        Instant now = clock.instant();
        AuditService.Actor actor = new AuditService.Actor(cu.userId(), cu.tenantId(), student.fullName(), Role.STUDENT.name());
        TranscriptRequest saved = tx.execute(status -> {
            UUID tenantId = TenantContext.require();
            jdbc.queryForObject("select pg_advisory_xact_lock(?)", Object.class, tenantId.getMostSignificantBits() ^ 0x7452414E53L);
            int seq = transcripts.lastSeq() + 1;
            TranscriptRequest row = new TranscriptRequest();
            row.setId(UUID.randomUUID());
            row.setSeq(seq);
            row.setNumber(TranscriptRules.number(seq));
            row.setStudentId(student.id());
            row.setUserId(student.userId());
            row.setMatricNumber(student.matricNumber());
            row.setFullName(student.fullName());
            row.setProgramme(student.programmeName());
            row.setType(checked.type());
            row.setDelivery(checked.delivery());
            row.setReceiverName(checked.receiverName());
            row.setReceiverEmail(checked.receiverEmail());
            row.setAddress(checked.address());
            row.setPurpose(checked.purpose());
            row.setFee(TranscriptRules.fee(checked.type(), checked.delivery()));
            row.setStatus("TO_CHECK");
            row.setCovers(content.covers());
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            transcripts.save(row);
            audit.record(new AuditService.Entry(tenantId, actor, "TRANSCRIPT_REQUESTED", "transcript", row.getId(),
                    student.fullName() + " asked for " + TranscriptRules.typeLabel(row.getType()).toLowerCase(Locale.ROOT) + " " + row.getNumber(),
                    null, Map.of("number", row.getNumber(), "type", row.getType(), "delivery", row.getDelivery() == null ? "" : row.getDelivery())));
            return row;
        });
        return view(saved);
    }

    /** TR-00 My transcripts, newest first. */
    public Requests mine(CurrentUser cu) {
        StudentRef student = studentResults.student(cu);
        List<Request> items = new ArrayList<>();
        for (TranscriptRequest row : transcripts.forStudent(student.id())) {
            items.add(view(row));
        }
        return new Requests(items);
    }

    /** TR-02 tracking of one of her requests. */
    public Request one(CurrentUser cu, UUID id) {
        StudentRef student = studentResults.student(cu);
        return view(own(student, id));
    }

    /** TR-03 "Download my copy": the watermarked copy, once the Registry has signed. */
    public byte[] myCopy(CurrentUser cu, UUID id) {
        StudentRef student = studentResults.student(cu);
        TranscriptRequest row = own(student, id);
        requireSigned(row);
        return pdf(row, student, true);
    }

    // ------------------------------------------------------------------ the Registry (RX-01, RX-02)

    /** RX-01: requests by status (TO_CHECK by default), matching the number, name or matric number, newest first. */
    public Page list(CurrentUser cu, String status, String q, int page, int size) {
        requireRead(cu);
        List<String> statuses = statuses(status);
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        String pattern = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        var found = transcripts.search(statuses, pattern, PageRequest.of(pageNumber, pageSize));
        List<Row> rows = new ArrayList<>();
        for (TranscriptRequest row : found.getContent()) {
            rows.add(row(row));
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String known : STATUSES) {
            counts.put(known, 0L);
        }
        for (Object[] count : transcripts.countByStatus()) {
            counts.put((String) count[0], (Long) count[1]);
        }
        return new Page(rows, pageNumber, pageSize, found.getTotalElements(), counts);
    }

    static List<String> statuses(String status) {
        String wanted = status == null || status.isBlank() ? "TO_CHECK" : status.trim().toUpperCase(Locale.ROOT);
        if (wanted.equals("ALL")) {
            return STATUSES;
        }
        if (!STATUSES.contains(wanted)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a status.",
                    Map.of("status", "Use TO_CHECK, ON_HOLD, SIGNED, REJECTED or ALL."));
        }
        return List.of(wanted);
    }

    /** RX-02: the request, the full transcript as it will print, and the checks before signing. */
    public Detail detail(CurrentUser cu, UUID id) {
        requireRead(cu);
        TranscriptRequest row = find(id);
        return detail(cu, row);
    }

    /** RX-02 "Sign": the verification code is created now; the receiver gets the link (email delivery) and the student is told. */
    public Detail sign(CurrentUser cu, UUID id) {
        requireAct(cu);
        TranscriptRequest row = find(id);
        if (row.getStatus().equals("ON_HOLD")) {
            throw new ApiException(HttpStatus.CONFLICT, "on_hold", "Release the hold first, then sign.");
        }
        if (!row.getStatus().equals("TO_CHECK")) {
            throw new ApiException(HttpStatus.CONFLICT, "already_decided", row.getNumber() + " is " + TranscriptRules.statusLabel(row.getStatus(),
                    row.getType(), row.getDelivery()).toLowerCase(Locale.ROOT) + ".");
        }
        requireNoHold(row.getStudentId());
        StudentRef student = studentOf(row);
        Content content = content(student);
        AuditService.Actor actor = actor(cu);
        Instant now = clock.instant();
        String code = newCode();
        TranscriptRequest signed = tx.execute(status -> {
            TranscriptRequest fresh = find(id);
            if (!fresh.getStatus().equals("TO_CHECK")) {
                throw new ApiException(HttpStatus.CONFLICT, "already_decided", fresh.getNumber() + " was decided a moment ago.");
            }
            fresh.setStatus("SIGNED");
            fresh.setCode(code);
            fresh.setCgpa(content.cgpa());
            fresh.setCovers(content.covers());
            fresh.setSignedAt(now);
            fresh.setSignedByName(actor.name());
            fresh.setUpdatedAt(now);
            transcripts.save(fresh);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "TRANSCRIPT_SIGNED", "transcript", fresh.getId(),
                    "Signed transcript " + fresh.getNumber() + " for " + fresh.getFullName(), Map.of("status", "TO_CHECK"),
                    Map.of("status", "SIGNED", "code", code)));
            return fresh;
        });
        tellStudent(signed, student, "results.transcript_signed", signedVars(signed));
        sendToReceiver(signed);
        return detail(cu, signed);
    }

    /** RX-02b "Put on hold": the student sees the reason and the Registry's message. */
    public Detail hold(CurrentUser cu, UUID id, HoldIn in) {
        requireAct(cu);
        String reason = in == null ? null : TranscriptRules.text(in.reason());
        String message = in == null ? null : TranscriptRules.text(in.message());
        if (reason == null || reason.length() < 5) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why it is on hold.", Map.of("reason", "Write the reason (at least 5 characters)."));
        }
        AuditService.Actor actor = actor(cu);
        Instant now = clock.instant();
        TranscriptRequest held = tx.execute(status -> {
            TranscriptRequest row = find(id);
            if (!row.getStatus().equals("TO_CHECK")) {
                throw new ApiException(HttpStatus.CONFLICT, "not_to_check", "Only a request being checked can be put on hold.");
            }
            row.setStatus("ON_HOLD");
            row.setHoldReason(trim(reason, 300));
            row.setHoldMessage(message == null ? null : trim(message, 1000));
            row.setHeldAt(now);
            row.setHeldByName(actor.name());
            row.setUpdatedAt(now);
            transcripts.save(row);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "TRANSCRIPT_HELD", "transcript", row.getId(),
                    "Put transcript " + row.getNumber() + " on hold: " + row.getHoldReason(), Map.of("status", "TO_CHECK"), Map.of("status", "ON_HOLD")));
            return row;
        });
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("number", held.getNumber());
        vars.put("reason", held.getHoldReason());
        vars.put("message", held.getHoldMessage() == null ? "" : held.getHoldMessage());
        tellStudent(held, studentOf(held), "results.transcript_held", vars);
        return detail(cu, held);
    }

    /** RX-02d "Release hold": back to being checked. */
    public Detail release(CurrentUser cu, UUID id) {
        requireAct(cu);
        AuditService.Actor actor = actor(cu);
        Instant now = clock.instant();
        TranscriptRequest released = tx.execute(status -> {
            TranscriptRequest row = find(id);
            if (!row.getStatus().equals("ON_HOLD")) {
                throw new ApiException(HttpStatus.CONFLICT, "not_on_hold", row.getNumber() + " is not on hold.");
            }
            row.setStatus("TO_CHECK");
            row.setUpdatedAt(now);
            transcripts.save(row);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "TRANSCRIPT_RELEASED", "transcript", row.getId(),
                    "Released the hold on transcript " + row.getNumber(), Map.of("status", "ON_HOLD"), Map.of("status", "TO_CHECK")));
            return row;
        });
        return detail(cu, released);
    }

    /** "Reject": not issued, with a reason the student sees (a refund, if paid, is arranged by the Registry). */
    public Detail reject(CurrentUser cu, UUID id, RejectIn in) {
        requireAct(cu);
        String reason = in == null ? null : TranscriptRules.text(in.reason());
        if (reason == null || reason.length() < 5) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why it cannot be issued.", Map.of("reason", "Write the reason (at least 5 characters)."));
        }
        AuditService.Actor actor = actor(cu);
        Instant now = clock.instant();
        TranscriptRequest rejected = tx.execute(status -> {
            TranscriptRequest row = find(id);
            if (!row.getStatus().equals("TO_CHECK") && !row.getStatus().equals("ON_HOLD")) {
                throw new ApiException(HttpStatus.CONFLICT, "already_decided", row.getNumber() + " is already decided.");
            }
            String before = row.getStatus();
            row.setStatus("REJECTED");
            row.setRejectedReason(trim(reason, 1000));
            row.setRejectedAt(now);
            row.setRejectedByName(actor.name());
            row.setUpdatedAt(now);
            transcripts.save(row);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "TRANSCRIPT_REJECTED", "transcript", row.getId(),
                    "Did not issue transcript " + row.getNumber() + ": " + row.getRejectedReason(), Map.of("status", before), Map.of("status", "REJECTED")));
            return row;
        });
        tellStudent(rejected, studentOf(rejected), "results.transcript_rejected", Map.of("number", rejected.getNumber(), "reason", rejected.getRejectedReason()));
        return detail(cu, rejected);
    }

    /** The signed transcript for printing (courier, collection) or checking: official, or watermarked for a student copy. */
    public byte[] registryPdf(CurrentUser cu, UUID id) {
        requireRead(cu);
        TranscriptRequest row = find(id);
        requireSigned(row);
        return pdf(row, studentOf(row), row.getType().equals("STUDENT_COPY"));
    }

    // ------------------------------------------------------------------ the public check (TR-04) and the receiver's link

    /** Anyone checks a transcript's code: who it is for, what it covers, the CGPA and who signed it. */
    public Verify verify(String code) {
        TranscriptRequest row = byCode(code);
        String university;
        try {
            university = peers.tenant().name();
        } catch (RuntimeException e) {
            university = null;
        }
        boolean official = row.getType().equals("OFFICIAL");
        String kind = official ? "Official transcript" : "Student copy (not official)";
        String message = "This " + kind.toLowerCase(Locale.ROOT) + " is genuine. Signed for the Registrar by " + row.getSignedByName()
                + " on " + Labels.longDay(row.getSignedAt()) + ".";
        return new Verify(
                true,
                true,
                new StudentName(row.getFullName(), row.getMatricNumber()),
                university,
                kind + " · " + row.getCovers(),
                null,
                row.getCgpa(),
                row.getSignedAt(),
                message,
                "TRANSCRIPT");
    }

    /** The receiver's link in the email: the signed official PDF, found by its verification code (email delivery only). */
    public byte[] receiverPdf(String code) {
        TranscriptRequest row = byCode(code);
        if (!row.getType().equals("OFFICIAL") || !"EMAIL".equals(row.getDelivery())) {
            throw ApiException.notFound();
        }
        return pdf(row, studentOf(row), false);
    }

    public String fileName(UUID id) {
        TranscriptRequest row = find(id);
        return "transcript-" + row.getNumber().toLowerCase(Locale.ROOT) + ".pdf";
    }

    // ------------------------------------------------------------------ content

    /** Every released semester (and every earlier one imported before the platform), with its courses, GPA and CGPA. */
    Content content(StudentRef student) {
        TermService.Worked worked = studentResults.worked(student);
        Set<UUID> released = new HashSet<>();
        for (Term term : terms.forStudent(student.id())) {
            if ("RELEASED".equals(term.getStatus())) {
                released.add(term.getSemesterId());
            }
        }
        Map<String, List<HistoryResult>> earlierByKey = new HashMap<>();
        for (HistoryResult earlier : history.forStudent(student.id())) {
            String key = ResultMath.key(earlier.getSessionName(), earlier.getSemesterNumber());
            earlierByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(earlier);
        }
        Map<UUID, Sheet> sheetById = sheetsOf(worked);
        List<SemesterBlock> blocks = new ArrayList<>();
        for (ResultMath.TermOut term : worked.terms()) {
            UUID semesterId = worked.semesterIds().get(term.key());
            if (semesterId != null && !released.contains(semesterId)) {
                continue;
            }
            List<CourseLine> lines = new ArrayList<>();
            if (semesterId == null) {
                for (HistoryResult earlier : earlierByKey.getOrDefault(term.key(), List.of())) {
                    lines.add(new CourseLine(earlier.getCourseCode(), earlier.getCourseTitle(), earlier.getUnits(), earlier.getTotal(), earlier.getGrade(),
                            earlier.getPoint()));
                }
            } else {
                for (SheetRow row : worked.rowsByKey().getOrDefault(term.key(), List.of())) {
                    Sheet sheet = sheetById.get(row.getSheetId());
                    lines.add(new CourseLine(sheet.getCourseCode(), sheet.getCourseTitle(), sheet.getUnits(), row.getTotal(), row.getGrade(), row.getPoint()));
                }
            }
            String source = semesterId == null ? "EARLIER" : "PLATFORM";
            blocks.add(new SemesterBlock(Directory.label(term.sessionName(), term.semesterNumber()), term.level(), lines, term.gpa(), term.cgpa(), source));
        }
        if (blocks.isEmpty()) {
            return new Content(blocks, null, null);
        }
        String covers = "covers " + blocks.get(0).label() + " to " + blocks.get(blocks.size() - 1).label();
        if (blocks.size() == 1) {
            covers = "covers " + blocks.get(0).label();
        }
        return new Content(blocks, blocks.get(blocks.size() - 1).cgpa(), covers);
    }

    private Map<UUID, Sheet> sheetsOf(TermService.Worked worked) {
        Set<UUID> ids = new HashSet<>();
        for (List<SheetRow> rows : worked.rowsByKey().values()) {
            for (SheetRow row : rows) {
                ids.add(row.getSheetId());
            }
        }
        Map<UUID, Sheet> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (Sheet sheet : sheets.findAllInTenant(ids)) {
            out.put(sheet.getId(), sheet);
        }
        return out;
    }

    private byte[] pdf(TranscriptRequest row, StudentRef student, boolean watermark) {
        Content content = content(student);
        TenantView university = peers.tenant();
        String shortName = university.shortName() == null ? "" : university.shortName();
        String title = row.getType().equals("OFFICIAL") ? "Official transcript" : "Transcript · student copy";
        List<String[]> details = new ArrayList<>();
        details.add(new String[]{"Name", row.getFullName()});
        details.add(new String[]{"Matric number", row.getMatricNumber()});
        details.add(new String[]{"Programme", row.getProgramme() == null ? "" : row.getProgramme()});
        details.add(new String[]{"Request", row.getNumber()});
        String cgpa = content.cgpa() == null ? "–" : content.cgpa().toPlainString();
        String summary = "Cumulative GPA " + cgpa + " · " + (content.covers() == null ? "" : content.covers());
        String signedLine = "Signed for the Registrar by " + row.getSignedByName() + " on " + Labels.longDay(row.getSignedAt()) + ".";
        String footer = "Verification code " + row.getCode() + " · check it at " + checkAt();
        return TranscriptPdf.render(new TranscriptPdf.Data(university.name(), shortName + " · Open and Distance e-Learning", university.primaryColor(), title,
                details, content.semesters(), summary, signedLine, footer, watermark));
    }

    // ------------------------------------------------------------------ views

    Request view(TranscriptRequest row) {
        boolean signed = row.getStatus().equals("SIGNED");
        return new Request(
                row.getId(),
                row.getNumber(),
                row.getType(),
                TranscriptRules.typeLabel(row.getType()),
                row.getDelivery(),
                TranscriptRules.deliveryLabel(row.getDelivery()),
                row.getReceiverName(),
                row.getReceiverEmail(),
                row.getAddress(),
                row.getPurpose(),
                row.getFee(),
                "₦" + String.format(Locale.ROOT, "%,d", row.getFee()),
                row.getStatus(),
                TranscriptRules.statusLabel(row.getStatus(), row.getType(), row.getDelivery()),
                row.getHoldReason(),
                row.getHoldMessage(),
                row.getRejectedReason(),
                signed ? row.getCode() : null,
                signed ? checkAt() : null,
                row.getSignedAt(),
                row.getSignedByName(),
                row.getCreatedAt(),
                steps(row),
                signed);
    }

    /** TR-02's timeline: asked, being checked (or on hold), then signed (or not issued). */
    static List<Step> steps(TranscriptRequest row) {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("REQUESTED", "Requested", true, row.getCreatedAt()));
        if (row.getHeldAt() != null) {
            steps.add(new Step("ON_HOLD", "On hold: " + row.getHoldReason(), true, row.getHeldAt()));
        }
        boolean decided = row.getStatus().equals("SIGNED") || row.getStatus().equals("REJECTED");
        steps.add(new Step("CHECKED", "Checked by the Registry", decided, decided ? row.getUpdatedAt() : null));
        if (row.getStatus().equals("REJECTED")) {
            steps.add(new Step("REJECTED", "Not issued: " + row.getRejectedReason(), true, row.getRejectedAt()));
        } else {
            String label = TranscriptRules.statusLabel("SIGNED", row.getType(), row.getDelivery());
            steps.add(new Step("SIGNED", label, row.getSignedAt() != null, row.getSignedAt()));
        }
        return steps;
    }

    private Row row(TranscriptRequest row) {
        String sendTo = row.getReceiverName();
        if (sendTo == null && row.getType().equals("STUDENT_COPY")) {
            sendTo = "The student (copy)";
        }
        if (sendTo == null) {
            sendTo = "Collect at the Registry";
        }
        return new Row(
                row.getId(),
                row.getNumber(),
                new StudentBrief(row.getStudentId(), row.getMatricNumber(), row.getFullName(), row.getProgramme()),
                TranscriptRules.typeLabel(row.getType()),
                TranscriptRules.deliveryLabel(row.getDelivery()),
                sendTo,
                row.getStatus(),
                TranscriptRules.statusLabel(row.getStatus(), row.getType(), row.getDelivery()),
                row.getCreatedAt());
    }

    private Detail detail(CurrentUser cu, TranscriptRequest row) {
        StudentRef student = studentOf(row);
        Content content = content(student);
        List<Hold> active = holds.activeForStudent(row.getStudentId());
        List<Check> checks = new ArrayList<>();
        checks.add(new Check("Published semesters included", !content.semesters().isEmpty(), content.covers()));
        if (active.isEmpty()) {
            checks.add(new Check("Holds", true, "None"));
        } else {
            checks.add(new Check("Holds", false, "Results held: " + holdLabel(active.get(0))));
        }
        checks.add(new Check("Fee", true, "₦" + String.format(Locale.ROOT, "%,d", row.getFee()) + " · confirm the payment before signing"));
        boolean acts = cu.activeRole() != null && ACT.contains(cu.activeRole());
        String status = row.getStatus();
        StudentBrief brief = new StudentBrief(row.getStudentId(), row.getMatricNumber(), row.getFullName(), row.getProgramme());
        return new Detail(
                view(row),
                brief,
                content.semesters(),
                content.cgpa(),
                content.covers(),
                checks,
                acts && status.equals("TO_CHECK") && active.isEmpty(),
                acts && status.equals("TO_CHECK"),
                acts && status.equals("ON_HOLD"),
                acts && (status.equals("TO_CHECK") || status.equals("ON_HOLD")));
    }

    static String holdLabel(Hold hold) {
        if (hold.getReason() == Hold.Reason.CONDUCT) {
            return "a conduct case";
        }
        return "the university's request";
    }

    // ------------------------------------------------------------------ helpers

    private void requireNoHold(UUID studentId) {
        List<Hold> active = holds.activeForStudent(studentId);
        if (active.isEmpty()) {
            return;
        }
        throw new ApiException(HttpStatus.CONFLICT, "on_hold", "Results are on hold (" + holdLabel(active.get(0))
                + "), so a transcript cannot be issued yet. Contact the Registry.");
    }

    private static void requireSigned(TranscriptRequest row) {
        if (!row.getStatus().equals("SIGNED")) {
            throw new ApiException(HttpStatus.CONFLICT, "not_signed", "The Registry has not signed " + row.getNumber() + " yet.");
        }
    }

    static void requireRead(CurrentUser cu) {
        if (cu.activeRole() == null || !READ.contains(cu.activeRole())) {
            throw ApiException.forbidden();
        }
    }

    static void requireAct(CurrentUser cu) {
        requireRead(cu);
        if (!ACT.contains(cu.activeRole())) {
            throw AccessService.readOnly();
        }
    }

    private TranscriptRequest own(StudentRef student, UUID id) {
        TranscriptRequest row = transcripts.findInTenant(id).orElse(null);
        if (row == null || !row.getStudentId().equals(student.id())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that transcript request.");
        }
        return row;
    }

    private TranscriptRequest find(UUID id) {
        return transcripts.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that transcript request."));
    }

    private TranscriptRequest byCode(String code) {
        String wanted = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        TranscriptRequest row = transcripts.byCode(wanted).orElse(null);
        if (row == null || !row.getStatus().equals("SIGNED")) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find a document with this code. Check the code on the document.");
        }
        return row;
    }

    private StudentRef studentOf(TranscriptRequest row) {
        StudentRef student = directory.roster().get(row.getStudentId());
        if (student == null) {
            throw new ApiException(HttpStatus.CONFLICT, "student_missing", "We could not find this student's record. Contact the ODeL office.");
        }
        return student;
    }

    /** "TRN-7K2M-X9QP": 8 characters from an alphabet without look-alikes. */
    String newCode() {
        StringBuilder code = new StringBuilder("TRN-");
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    private String checkAt() {
        try {
            return peers.portal() + "/verify-results";
        } catch (RuntimeException e) {
            return "/verify-results";
        }
    }

    private AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        String role = cu.activeRole() == null ? null : cu.activeRole().name();
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, role);
    }

    private Map<String, Object> signedVars(TranscriptRequest row) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("number", row.getNumber());
        vars.put("type", TranscriptRules.typeLabel(row.getType()));
        vars.put("status", TranscriptRules.statusLabel(row.getStatus(), row.getType(), row.getDelivery()));
        vars.put("delivery", deliveryNote(row));
        vars.put("code", row.getCode());
        vars.put("checkAt", checkAt());
        return vars;
    }

    static String deliveryNote(TranscriptRequest row) {
        if (row.getType().equals("STUDENT_COPY")) {
            return "Your copy is ready to download.";
        }
        if ("EMAIL".equals(row.getDelivery())) {
            return "It has been emailed to " + row.getReceiverName() + ".";
        }
        if ("COURIER".equals(row.getDelivery())) {
            return "It is being printed and sent by courier.";
        }
        return "Collect it at the Registry.";
    }

    private void tellStudent(TranscriptRequest row, StudentRef student, String template, Map<String, ?> vars) {
        Map<String, Object> all = new LinkedHashMap<>(vars);
        String link = "/results/transcripts/" + row.getId();
        all.put("name", student.firstName() == null ? student.fullName() : student.firstName());
        all.put("url", portal() + link);
        peers.sendAll(List.of(new Message(student.userId(), student.email(), template, all, link, peers.look())));
    }

    private void sendToReceiver(TranscriptRequest row) {
        if (!row.getType().equals("OFFICIAL") || !"EMAIL".equals(row.getDelivery()) || row.getReceiverEmail() == null) {
            return;
        }
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("receiver", row.getReceiverName());
        vars.put("student", row.getFullName());
        vars.put("matric", row.getMatricNumber());
        vars.put("purpose", row.getPurpose() == null ? "" : " (" + row.getPurpose() + ")");
        vars.put("downloadUrl", portal() + "/api/v1/public/results/verify/" + row.getCode() + "/transcript.pdf");
        vars.put("code", row.getCode());
        vars.put("checkAt", checkAt());
        vars.put("signedBy", row.getSignedByName());
        vars.put("signedOn", Labels.longDay(row.getSignedAt()));
        peers.sendAll(List.of(new Message(null, row.getReceiverEmail(), "results.transcript_sent", vars, null, peers.look())));
    }

    private String portal() {
        try {
            return peers.portal();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String trim(String text, int max) {
        if (text.length() > max) {
            return text.substring(0, max);
        }
        return text;
    }
}
