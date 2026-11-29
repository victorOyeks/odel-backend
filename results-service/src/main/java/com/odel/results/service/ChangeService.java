package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.ApprovalDtos.NoteIn;
import com.odel.results.dto.ApprovalDtos.Noted;
import com.odel.results.dto.ChangeDtos.*;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SheetDtos.UploadLink;
import com.odel.results.dto.SheetDtos.UploadLinkIn;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Changes after submission (RS-07 … RS-11d): the lecturer asks with a reason and evidence, the HOD approves, the ODeL director signs off and
 * the change applies at once (new GPA and CGPA, an amended statement, the student told, the portal updated); then Senate notes it.
 */
@Service
public class ChangeService {
    private final ChangeRequestRepository changes;
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final SheetService sheetService;
    private final PublishService publish;
    private final Directory directory;
    private final AccessService access;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final StorageService storage;
    private final Clock clock;

    public ChangeService(ChangeRequestRepository changes, SheetRepository sheets, SheetRowRepository rows, SheetService sheetService, @Lazy PublishService publish,
                         Directory directory, AccessService access, PeerClient peers, Notifier notifier, AuditService audit, StorageService storage, Clock clock) {
        this.changes = changes;
        this.sheets = sheets;
        this.rows = rows;
        this.sheetService = sheetService;
        this.publish = publish;
        this.directory = directory;
        this.access = access;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.storage = storage;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public UploadLink evidenceLink(CurrentUser cu, UploadLinkIn in) {
        AccessService.requireAny(cu, Role.LECTURER);
        String name = in.fileName() == null ? "" : in.fileName().trim().toLowerCase(Locale.ROOT);
        Map<String, String> f = new LinkedHashMap<>();
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
        if (!List.of("pdf", "jpg", "jpeg", "png").contains(ext)) f.put("fileName", "Upload the evidence as a PDF or a photo (JPG or PNG).");
        if (in.size() != null && in.size() > 5L * 1024 * 1024) f.put("size", "The file is over 5 MB.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        String key = "results/" + TenantContext.require() + "/evidence-" + UUID.randomUUID() + "." + ext;
        Duration ttl = Duration.ofMinutes(15);
        String type = ext.equals("pdf") ? "application/pdf" : ext.equals("png") ? "image/png" : "image/jpeg";
        return new UploadLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", type), clock.instant().plus(ttl));
    }

    // ------------------------------------------------------------------ ask (RS-07)

    @Transactional
    public ChangeView create(CurrentUser cu, UUID sheetId, ChangeIn in) {
        Sheet s = sheetService.sheet(sheetId);
        access.requireLecturer(cu, s);
        if (s.editable()) {
            throw new ApiException(HttpStatus.CONFLICT, "sheet_editable", s.getCourseCode() + " is not submitted yet: change the score on the sheet itself.");
        }
        if (in.studentId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the student.", Map.of("studentId", "Choose the student."));
        SheetRow r = rows.find(sheetId, in.studentId()).orElseThrow(ApiException::notFound);
        if (changes.open(sheetId, in.studentId()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "change_open", "A change for " + r.getFullName() + " in " + s.getCourseCode() + " is already waiting. Wait for its decision.");
        }
        Rules rules = sheetService.rulesFor(s, sheetService.frozenRules(s), null, r.getProgrammeId());
        String part = in.part() == null ? "" : in.part().trim().toUpperCase(Locale.ROOT);
        Map<String, String> f = new LinkedHashMap<>();
        if (!part.equals("CA") && !part.equals("EXAM")) f.put("part", "Choose coursework or exam.");
        int max = part.equals("CA") ? rules.caWeight() : rules.examWeight();
        BigDecimal score = in.newScore();
        if (score == null) f.put("newScore", "Enter the new score.");
        else if (score.signum() < 0 || score.compareTo(BigDecimal.valueOf(max)) > 0 || !SheetService.half(score)) {
            f.put("newScore", (part.equals("CA") ? "Coursework" : "Exam") + " is out of " + max + ": enter 0 to " + max + " (halves allowed).");
        }
        String reason = in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 10 || reason.length() > 1000) f.put("reason", "Say why the score must change (10 to 1,000 characters).");
        String evidence = in.evidence() == null ? "" : in.evidence().trim();
        if (evidence.length() < 5 || evidence.length() > 1000) f.put("evidence", "Describe the evidence (for example \"Script page 4 re-marked\"), 5 to 1,000 characters.");
        String key = in.evidenceKey() == null || in.evidenceKey().isBlank() ? null : in.evidenceKey().trim();
        if (key != null && (!key.startsWith("results/" + TenantContext.require() + "/evidence-") || key.contains(".."))) f.put("evidenceKey", "Upload the evidence again.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        BigDecimal old = part.equals("CA") ? r.getCa() : ResultMath.scaleExam(r.getExam(), r.getExamMax(), rules.examWeight());
        ResultMath.Graded after = preview(rules, r, part, score);
        if (old != null && old.compareTo(score) == 0) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The new score is the same as the old one.", Map.of("newScore", "The new score is the same as the old one."));
        ChangeRequest c = new ChangeRequest();
        c.setId(UUID.randomUUID());
        c.setSheetId(sheetId);
        c.setSemesterId(s.getSemesterId());
        c.setStudentId(r.getStudentId());
        c.setPart(part);
        c.setOldScore(old);
        c.setNewScore(score.setScale(2, RoundingMode.HALF_UP));
        c.setOldTotal(r.getTotal());
        c.setOldGrade(r.getGrade());
        c.setOldPoint(r.getPoint());
        c.setNewTotal(after.total());
        c.setNewGrade(after.grade());
        c.setNewPoint(after.point());
        c.setReason(reason);
        c.setEvidence(evidence);
        c.setEvidenceKey(key);
        c.setStatus(ChangeRequest.Status.WAITING_HOD);
        AuditService.Actor actor = access.actor(cu);
        c.setRequestedBy(cu.userId());
        c.setRequestedByName(actor.name());
        c.setRequestedAt(clock.instant());
        changes.save(c);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CHANGE_REQUESTED", "change_request", c.getId(),
                actor.name() + " asked to change " + r.getFullName() + "'s " + (part.equals("CA") ? "coursework" : "exam") + " in " + s.getCourseCode() + ": "
                        + Labels.score(old) + " → " + Labels.score(score) + " (" + c.getOldGrade() + " → " + c.getNewGrade() + ")",
                Map.of("score", String.valueOf(Labels.score(old)), "grade", String.valueOf(c.getOldGrade())),
                SheetService.withRefs(s, Map.of("studentId", r.getStudentId().toString(), "part", part, "score", Labels.score(score), "grade", String.valueOf(c.getNewGrade()), "reason", reason))));
        tell(c, s, r, "HOD");
        return view(c, s, r);
    }

    static ResultMath.Graded preview(Rules rules, SheetRow r, String part, BigDecimal score) {
        BigDecimal ca = part.equals("CA") ? score : r.getCa();
        BigDecimal exam = part.equals("EXAM") ? score : r.getExam();
        BigDecimal max = part.equals("EXAM") ? BigDecimal.valueOf(rules.examWeight()) : r.getExamMax();
        String status = part.equals("EXAM") ? "SCORED" : r.getExamStatus();
        return ResultMath.grade(rules, ca, exam, max, status, r.getDecision());
    }

    private void tell(ChangeRequest c, Sheet s, SheetRow r, String step) {
        List<UUID> to = step.equals("HOD") ? access.approvers("HOD", s.getDepartmentId(), null) : access.approvers("DIRECTOR", null, null);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", s.getCourseCode());
        v.put("student", r.getFullName() + " (" + r.getMatricNumber() + ")");
        v.put("change", (c.getPart().equals("CA") ? "Coursework " : "Exam ") + Labels.score(c.getOldScore()) + " → " + Labels.score(c.getNewScore())
                + " (" + c.getOldGrade() + " → " + c.getNewGrade() + ")");
        v.put("lecturer", c.getRequestedByName());
        v.put("reason", c.getReason());
        v.put("step", step.equals("HOD") ? "your approval as HOD" : "your sign-off as ODeL director");
        notifier.toStaff(to, "results.change_waiting", v, Notifier.CHANGES_LINK);
    }

    // ------------------------------------------------------------------ lists

    @Transactional(readOnly = true)
    public ChangeList list(CurrentUser cu, String status, UUID semesterId) {
        access.requireStaff(cu);
        List<ChangeView> out = new ArrayList<>();
        Role role = cu.activeRole();
        Set<UUID> depts = role == Role.HOD ? access.scopes(cu.userId(), Role.HOD) : Set.of();
        Set<UUID> facs = role == Role.DEAN ? access.scopes(cu.userId(), Role.DEAN) : Set.of();
        for (ChangeRequest c : changes.newestFirst()) {
            if (status != null && !status.isBlank() && !c.getStatus().name().equalsIgnoreCase(status)) continue;
            if (semesterId != null && !semesterId.equals(c.getSemesterId())) continue;
            Sheet s = sheets.findInTenant(c.getSheetId()).orElse(null);
            if (s == null) continue;
            boolean sees = switch (role) {
                case LECTURER -> cu.userId().equals(c.getRequestedBy());
                case HOD -> depts.contains(s.getDepartmentId());
                case DEAN -> facs.contains(s.getFacultyId());
                default -> AccessService.SEE_ALL.contains(role);
            };
            if (!sees) continue;
            out.add(view(c, s, rows.find(c.getSheetId(), c.getStudentId()).orElse(null)));
        }
        return new ChangeList(out);
    }

    /** The requests waiting for the caller: the HOD's first approval, the director's sign-off. */
    public List<ChangeView> waitingFor(CurrentUser cu) {
        Role role = cu.activeRole();
        ChangeRequest.Status want = role == Role.HOD ? ChangeRequest.Status.WAITING_HOD : role == Role.ODEL_DIRECTOR ? ChangeRequest.Status.WAITING_DIRECTOR : null;
        if (want == null) return List.of();
        return list(cu, want.name(), null).items();
    }

    /** Applied changes Senate has not noted yet (RS-17c). */
    public List<ChangeView> toNote(UUID semesterId) {
        List<ChangeView> out = new ArrayList<>();
        for (ChangeRequest c : changes.newestFirst()) {
            if (c.getStatus() != ChangeRequest.Status.APPLIED || c.getSenateNotedAt() != null || !c.getSemesterId().equals(semesterId)) continue;
            Sheet s = sheets.findInTenant(c.getSheetId()).orElse(null);
            if (s != null) out.add(view(c, s, rows.find(c.getSheetId(), c.getStudentId()).orElse(null)));
        }
        return out;
    }

    // ------------------------------------------------------------------ decisions

    @Transactional
    public ChangeView approve(CurrentUser cu, UUID id) {
        ChangeRequest c = changes.findInTenant(id).orElseThrow(ApiException::notFound);
        Sheet s = sheetService.sheet(c.getSheetId());
        SheetRow r = rows.find(c.getSheetId(), c.getStudentId()).orElseThrow(ApiException::notFound);
        if (c.getStatus() != ChangeRequest.Status.WAITING_HOD) throw notWaiting(c);
        if (!access.actsAt(cu, "HOD", s)) throw notYours("the HOD of the course's department");
        AuditService.Actor actor = access.actor(cu);
        c.setStatus(ChangeRequest.Status.WAITING_DIRECTOR);
        c.setHodByName(actor.name());
        c.setHodAt(clock.instant());
        changes.save(c);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CHANGE_HOD_APPROVED", "change_request", c.getId(),
                actor.name() + " approved the change to " + r.getFullName() + "'s " + s.getCourseCode() + " score", null,
                SheetService.withRefs(s, Map.of("studentId", r.getStudentId().toString()))));
        tell(c, s, r, "DIRECTOR");
        return view(c, s, r);
    }

    @Transactional
    public ChangeView signOff(CurrentUser cu, UUID id) {
        ChangeRequest c = changes.findInTenant(id).orElseThrow(ApiException::notFound);
        Sheet s = sheetService.sheet(c.getSheetId());
        SheetRow r = rows.find(c.getSheetId(), c.getStudentId()).orElseThrow(ApiException::notFound);
        if (c.getStatus() != ChangeRequest.Status.WAITING_DIRECTOR) throw notWaiting(c);
        if (cu.activeRole() != Role.ODEL_DIRECTOR) throw notYours("the ODeL director");
        AuditService.Actor actor = access.actor(cu);
        Map<String, Object> before = SheetService.rowValues(r);
        if (c.getPart().equals("CA")) {
            r.setCa(c.getNewScore());
        } else {
            Rules rules = sheetService.rulesFor(s, sheetService.frozenRules(s), null, r.getProgrammeId());
            r.setExam(c.getNewScore());
            r.setExamMax(BigDecimal.valueOf(rules.examWeight()));
            r.setExamSource("CHANGE");
            r.setExamStatus("SCORED");
        }
        sheetService.regrade(s, List.of(r), null);
        r.setChanged(true);
        r.setUpdatedAt(clock.instant());
        rows.save(r);
        c.setNewTotal(r.getTotal());
        c.setNewGrade(r.getGrade());
        c.setNewPoint(r.getPoint());
        c.setStatus(ChangeRequest.Status.APPLIED);
        c.setDirectorByName(actor.name());
        c.setDirectorAt(clock.instant());
        sheetService.event(s, "CHANGED", null, r.getFullName() + ": " + c.getOldGrade() + " → " + c.getNewGrade(), null, actor);
        PublishService.Effect effect = publish.afterChange(s, r, c);
        if (effect != null) {
            c.setGpaBefore(effect.gpaBefore());
            c.setGpaAfter(effect.gpaAfter());
            c.setCgpaBefore(effect.cgpaBefore());
            c.setCgpaAfter(effect.cgpaAfter());
        }
        changes.save(c);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CHANGE_APPLIED", "change_request", c.getId(),
                actor.name() + " signed off the change to " + r.getFullName() + "'s " + s.getCourseCode() + " score: " + c.getOldGrade() + " → " + c.getNewGrade()
                        + (effect == null ? "" : " (GPA " + Labels.gpa(effect.gpaBefore()) + " → " + Labels.gpa(effect.gpaAfter()) + ", CGPA "
                        + Labels.gpa(effect.cgpaBefore()) + " → " + Labels.gpa(effect.cgpaAfter()) + ")"),
                before, SheetService.withRefs(s, SheetService.rowValues(r))));
        decided(c, s, r, true, null);
        return view(c, s, r);
    }

    @Transactional
    public ChangeView decline(CurrentUser cu, UUID id, DeclineIn in) {
        ChangeRequest c = changes.findInTenant(id).orElseThrow(ApiException::notFound);
        Sheet s = sheetService.sheet(c.getSheetId());
        SheetRow r = rows.find(c.getSheetId(), c.getStudentId()).orElseThrow(ApiException::notFound);
        String step;
        if (c.getStatus() == ChangeRequest.Status.WAITING_HOD) {
            if (!access.actsAt(cu, "HOD", s)) throw notYours("the HOD of the course's department");
            step = "HOD";
        } else if (c.getStatus() == ChangeRequest.Status.WAITING_DIRECTOR) {
            if (cu.activeRole() != Role.ODEL_DIRECTOR) throw notYours("the ODeL director");
            step = "DIRECTOR";
        } else throw notWaiting(c);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 5 || reason.length() > 1000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why the change is declined (at least 5 characters).", Map.of("reason", "Say why the change is declined (at least 5 characters)."));
        }
        AuditService.Actor actor = access.actor(cu);
        c.setStatus(ChangeRequest.Status.DECLINED);
        c.setDeclinedByName(actor.name());
        c.setDeclinedAt(clock.instant());
        c.setDeclinedStep(step);
        c.setDeclineReason(reason);
        changes.save(c);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CHANGE_DECLINED", "change_request", c.getId(),
                actor.name() + " declined the change to " + r.getFullName() + "'s " + s.getCourseCode() + " score: " + reason, null,
                SheetService.withRefs(s, Map.of("studentId", r.getStudentId().toString(), "reason", reason))));
        decided(c, s, r, false, step);
        return view(c, s, r);
    }

    private void decided(ChangeRequest c, Sheet s, SheetRow r, boolean applied, String declinedStep) {
        List<UUID> to = new ArrayList<>(List.of(c.getRequestedBy()));
        if ("DIRECTOR".equals(declinedStep)) to.addAll(access.approvers("HOD", s.getDepartmentId(), null));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", s.getCourseCode());
        v.put("student", r.getFullName() + " (" + r.getMatricNumber() + ")");
        v.put("outcome", applied ? "approved and applied" : "declined");
        v.put("detail", applied ? "The new grade is " + c.getNewGrade() + "." : "Reason: " + c.getDeclineReason());
        notifier.toStaff(to, "results.change_decided", v, Notifier.CHANGES_LINK);
    }

    @Transactional
    public Noted note(CurrentUser cu, NoteIn in) {
        AccessService.requireAny(cu, Role.REGISTRY, Role.ODEL_ADMIN);
        String minute = in.minuteRef() == null ? "" : in.minuteRef().trim();
        if (minute.length() < 3 || minute.length() > 60) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Enter Senate's minute reference.", Map.of("minuteRef", "Enter Senate's minute reference."));
        }
        if (in.ids() == null || in.ids().isEmpty()) throw ApiException.badRequest("invalid", "Choose the changes Senate noted.");
        AuditService.Actor actor = access.actor(cu);
        int n = 0;
        for (UUID id : in.ids()) {
            ChangeRequest c = changes.findInTenant(id).orElseThrow(ApiException::notFound);
            if (c.getStatus() != ChangeRequest.Status.APPLIED || c.getSenateNotedAt() != null) continue;
            c.setSenateNotedAt(clock.instant());
            c.setSenateMinuteRef(minute);
            changes.save(c);
            n++;
            Sheet s = sheetService.sheet(c.getSheetId());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CHANGES_NOTED", "change_request", c.getId(),
                    actor.name() + " recorded that Senate noted the " + s.getCourseCode() + " change (minute " + minute + ")", null,
                    SheetService.withRefs(s, Map.of("minuteRef", minute))));
        }
        return new Noted(n);
    }

    static ApiException notWaiting(ChangeRequest c) {
        return new ApiException(HttpStatus.CONFLICT, "not_waiting", "This change is already " + (c.getStatus() == ChangeRequest.Status.APPLIED ? "applied" :
                c.getStatus() == ChangeRequest.Status.DECLINED ? "declined" : "with the ODeL director") + ".");
    }

    static ApiException notYours(String who) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_step", "This change waits for " + who + ".");
    }

    // ------------------------------------------------------------------ view

    public ChangeView view(ChangeRequest c, Sheet s, SheetRow r) {
        String label = switch (c.getStatus()) {
            case WAITING_HOD -> "Waiting for the HOD";
            case WAITING_DIRECTOR -> "Waiting for the ODeL director";
            case APPLIED -> c.getSenateNotedAt() == null ? "Applied · waiting for Senate to note" : "Applied · noted by Senate";
            case DECLINED -> "Declined";
        };
        String evidenceUrl = c.getEvidenceKey() == null ? null : storage.presignGet(c.getEvidenceKey(), Duration.ofMinutes(15));
        return new ChangeView(c.getId(), c.getSheetId(), SheetService.course(s),
                r == null ? new StudentBrief(c.getStudentId(), null, null) : new StudentBrief(r.getStudentId(), r.getMatricNumber(), r.getFullName()),
                c.getPart(), new Score(c.getOldScore(), c.getOldTotal(), c.getOldGrade(), c.getOldPoint()),
                new Score(c.getNewScore(), c.getNewTotal(), c.getNewGrade(), c.getNewPoint()), c.getReason(), c.getEvidence(), evidenceUrl,
                c.getStatus().name(), label, c.getRequestedByName(), c.getRequestedAt(),
                c.getHodAt() == null ? null : new StepDone(c.getHodByName(), c.getHodAt(), "HOD · " + c.getHodByName() + " · approved " + Labels.shortDay(c.getHodAt())),
                c.getDirectorAt() == null ? null : new StepDone(c.getDirectorByName(), c.getDirectorAt(), "ODeL director · " + c.getDirectorByName() + " · signed off " + Labels.shortDay(c.getDirectorAt())),
                c.getDeclinedAt() == null ? null : new Declined(c.getDeclinedByName(), c.getDeclinedAt(), c.getDeclineReason(), c.getDeclinedStep()),
                c.getGpaAfter() == null ? null : new Effect(c.getGpaBefore(), c.getGpaAfter(), c.getCgpaBefore(), c.getCgpaAfter()),
                c.getSenateNotedAt() == null ? null : new SenateNoted(c.getSenateMinuteRef(), c.getSenateNotedAt()));
    }
}
