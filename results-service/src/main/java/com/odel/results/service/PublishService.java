package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.ChangeDtos.StudentBrief;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.PublishDtos.*;
import com.odel.results.dto.SheetDtos.SemesterRef;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Publishing (RS-15 …): the ODeL director releases a semester's approved sheets now or at a set time. Holds only for a conduct case or the
 * university's request, never for fees. Released students are told, get a statement, their carry-overs go to registration and their
 * results to the university portal. Also what follows a change to published results.
 */
@Service
public class PublishService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final PublicationRepository publications;
    private final HoldRepository holds;
    private final TermRepository terms;
    private final TermService termService;
    private final SheetService sheetService;
    private final SettingsService settings;
    private final SyncService sync;
    private final Directory directory;
    private final AccessService access;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final Clock clock;

    public PublishService(SheetRepository sheets, SheetRowRepository rows, PublicationRepository publications, HoldRepository holds, TermRepository terms,
                          TermService termService, SheetService sheetService, SettingsService settings, SyncService sync, Directory directory,
                          AccessService access, PeerClient peers, Notifier notifier, AuditService audit, Clock clock) {
        this.sheets = sheets;
        this.rows = rows;
        this.publications = publications;
        this.holds = holds;
        this.terms = terms;
        this.termService = termService;
        this.sheetService = sheetService;
        this.settings = settings;
        this.sync = sync;
        this.directory = directory;
        this.access = access;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ RS-15 preview

    @Transactional(readOnly = true)
    public PublishView preview(CurrentUser cu, UUID semesterId) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY, Role.MANAGEMENT);
        SemesterItem sem = directory.require(semesterId);
        List<Sheet> all = sheets.forSemester(sem.id());
        List<String> steps = settings.steps();
        List<Sheet> approved = all.stream().filter(s -> s.getStatus() == Sheet.Status.APPROVED).toList();
        List<WaitingSheet> waiting = all.stream().filter(s -> s.getStatus() != Sheet.Status.APPROVED && s.getStatus() != Sheet.Status.PUBLISHED)
                .map(s -> new WaitingSheet(s.getCourseCode(), sheetService.statusLabel(s, steps))).toList();
        Set<UUID> students = rows.forSheets(approved.stream().map(Sheet::getId).toList()).stream().map(SheetRow::getStudentId).collect(Collectors.toSet());
        List<Hold> active = holds.forSemester(sem.id()).stream().filter(h -> h.getStatus() == Hold.Status.ACTIVE).toList();
        Set<UUID> held = active.stream().map(Hold::getStudentId).filter(students::contains).collect(Collectors.toSet());
        List<Publication> pubs = publications.forSemester(sem.id());
        Scheduled scheduled = pubs.stream().filter(p -> p.getStatus() == Publication.Status.SCHEDULED).findFirst()
                .map(p -> new Scheduled(p.getId(), p.getScheduledFor(), Labels.at(p.getScheduledFor()))).orElse(null);
        List<Done> done = pubs.stream().filter(p -> p.getStatus() == Publication.Status.DONE)
                .map(p -> new Done(p.getId(), p.getPublishedAt(), Labels.at(p.getPublishedAt()), p.getReleased(), p.getHeld(), p.getSheets(), p.getByName())).toList();
        return new PublishView(new SemesterRef(sem.id(), Directory.label(sem)), new SheetCounts(approved.size(), all.size(), waiting),
                new StudentCounts(students.size() - held.size(), held.size(), students.size()),
                new HoldCounts((int) active.stream().filter(h -> h.getReason() == Hold.Reason.CONDUCT).count(), (int) active.stream().filter(h -> h.getReason() == Hold.Reason.UNIVERSITY).count()),
                scheduled, done, "Held results are never for fees. Corrections after publishing go through a change request.",
                cu.activeRole() == Role.ODEL_DIRECTOR && !approved.isEmpty());
    }

    // ------------------------------------------------------------------ RS-15c/e publish now or later

    @Transactional
    public PublicationView publish(CurrentUser cu, PublishIn in) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR);
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.badRequest("confirm_needed", "Confirm publishing: students are told at once and it cannot be undone (corrections go through a change request).");
        }
        SemesterItem sem = directory.require(in.semesterId());
        AuditService.Actor actor = access.actor(cu);
        String when = in.when() == null ? "NOW" : in.when().trim().toUpperCase(Locale.ROOT);
        long approved = sheets.forSemester(sem.id()).stream().filter(s -> s.getStatus() == Sheet.Status.APPROVED).count();
        if (approved == 0) throw new ApiException(HttpStatus.CONFLICT, "nothing_to_publish", "No course sheets are approved " + (settings.steps().contains("SENATE") ? "by Senate " : "") + "yet.");
        if (when.equals("LATER")) {
            Instant now = clock.instant();
            Map<String, String> f = new LinkedHashMap<>();
            if (in.at() == null) f.put("at", "Choose the date and time to publish.");
            else if (!in.at().isAfter(now)) f.put("at", "Choose a time in the future.");
            else if (in.at().isAfter(now.plus(Duration.ofDays(60)))) f.put("at", "Choose a time within the next 60 days.");
            if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
            if (publications.scheduled(sem.id()).isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "already_scheduled", "Publishing is already scheduled for " + Directory.label(sem) + ". Cancel that schedule first.");
            }
            Publication p = new Publication();
            p.setId(UUID.randomUUID());
            p.setSemesterId(sem.id());
            p.setStatus(Publication.Status.SCHEDULED);
            p.setScheduledFor(in.at());
            p.setById(cu.userId());
            p.setByName(actor.name());
            p.setCreatedAt(now);
            publications.save(p);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_PUBLISH_SCHEDULED", "publication", p.getId(),
                    actor.name() + " scheduled publishing " + Directory.label(sem) + " for " + Labels.at(in.at()), null,
                    Map.of("semesterId", sem.id().toString(), "at", in.at().toString())));
            return view(p, "Results will be published on " + Labels.at(in.at()) + ".");
        }
        if (!when.equals("NOW")) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose now or later.", Map.of("when", "Choose now or later."));
        Publication p = run(sem, actor, cu.userId(), null);
        return view(p, Labels.plural(p.getReleased(), "student's results", "students' results") + " published · " + p.getHeld() + " held");
    }

    @Transactional
    public void cancel(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR);
        Publication p = publications.findInTenant(id).orElseThrow(ApiException::notFound);
        if (p.getStatus() != Publication.Status.SCHEDULED) throw new ApiException(HttpStatus.CONFLICT, "not_scheduled", "This publication is not scheduled any more.");
        p.setStatus(Publication.Status.CANCELLED);
        publications.save(p);
        AuditService.Actor actor = access.actor(cu);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_PUBLISH_CANCELLED", "publication", p.getId(),
                actor.name() + " cancelled the publishing scheduled for " + Labels.at(p.getScheduledFor()), null, Map.of("semesterId", p.getSemesterId().toString())));
    }

    /** The job: scheduled publications that are due (per university, in its own transaction). */
    @Transactional
    public int runDue(Instant now) {
        int n = 0;
        for (Publication p : publications.due(now)) {
            SemesterItem sem = directory.semester(p.getSemesterId());
            AuditService.Actor actor = new AuditService.Actor(p.getById(), TenantContext.require(), p.getByName(), Role.ODEL_DIRECTOR.name());
            run(sem, actor, p.getById(), p);
            n++;
        }
        return n;
    }

    /** Publishes every approved sheet of the semester now. */
    Publication run(SemesterItem sem, AuditService.Actor actor, UUID byId, Publication scheduled) {
        Instant now = clock.instant();
        Publication p = scheduled != null ? scheduled : new Publication();
        if (scheduled == null) {
            p.setId(UUID.randomUUID());
            p.setSemesterId(sem.id());
            p.setById(byId);
            p.setByName(actor.name());
            p.setCreatedAt(now);
        }
        List<Sheet> approved = sheets.forSemester(sem.id()).stream().filter(s -> s.getStatus() == Sheet.Status.APPROVED).toList();
        for (Sheet s : approved) {
            s.setStatus(Sheet.Status.PUBLISHED);
            s.setPublishedAt(now);
            s.setPublicationId(p.getId());
            s.setUpdatedAt(now);
            sheets.save(s);
            sheetService.event(s, "PUBLISHED", null, scheduled != null ? "Scheduled for " + Labels.at(scheduled.getScheduledFor()) : null, null, actor);
        }
        sheets.flush();
        List<SheetRow> published = rows.forSheets(approved.stream().map(Sheet::getId).toList());
        Set<UUID> studentIds = published.stream().map(SheetRow::getStudentId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, StudentRef> roster = directory.roster();
        List<Saved> saved = recompute(studentIds, roster, sem, false);
        int released = 0, held = 0;
        List<Notifier.ToStudent> messages = new ArrayList<>();
        Set<UUID> releasedIds = new HashSet<>();
        for (Saved s : saved) {
            Term t = s.term();
            if (!t.getSemesterId().equals(sem.id())) continue;
            StudentRef st = roster.get(t.getStudentId());
            if ("HELD".equals(t.getStatus())) {
                held++;
                if (s.created()) messages.add(heldMessage(st, sem, holds.active(t.getStudentId(), sem.id()).orElse(null)));
            } else {
                released++;
                releasedIds.add(t.getStudentId());
                if (s.created() || t.getToldAt() == null || !Objects.equals(s.gpaBefore(), t.getGpa())) {
                    messages.addAll(releasedMessages(st, sem, t));
                    t.setToldAt(now);
                    terms.save(t);
                }
            }
        }
        notifier.toStudents(messages);
        carryOvers(published.stream().filter(r -> releasedIds.contains(r.getStudentId())).toList(), approved, sem.sessionName());
        List<SheetRow> toPortal = published.stream().filter(r -> releasedIds.contains(r.getStudentId())).toList();
        if (!toPortal.isEmpty()) sync.batch(sem.id(), "PUBLICATION", Directory.label(sem) + " · published " + Labels.shortDay(now), toPortal);
        p.setStatus(Publication.Status.DONE);
        p.setPublishedAt(now);
        p.setReleased(released);
        p.setHeld(held);
        p.setSheets(approved.size());
        publications.save(p);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_PUBLISHED", "publication", p.getId(),
                actor.name() + " published " + Directory.label(sem) + ": " + released + " released, " + held + " held, " + approved.size() + " course sheets", null,
                Map.of("semesterId", sem.id().toString(), "released", released, "held", held, "sheets", approved.size())));
        return p;
    }

    record Saved(Term term, boolean created, BigDecimal gpaBefore, BigDecimal cgpaBefore) {}

    /** Works the students' semesters out again and saves the published ones (grouped by programme for the standing rules). */
    List<Saved> recompute(Collection<UUID> studentIds, Map<UUID, StudentRef> roster, SemesterItem sem, boolean amend) {
        Map<UUID, List<UUID>> byProgramme = new HashMap<>();
        for (UUID id : studentIds) {
            StudentRef s = roster.get(id);
            byProgramme.computeIfAbsent(s == null ? null : s.programmeId(), k -> new ArrayList<>()).add(id);
        }
        GradingInForce g = directory.grading(sem.sessionId());
        List<Saved> out = new ArrayList<>();
        for (Map.Entry<UUID, List<UUID>> e : byProgramme.entrySet()) {
            Standing st = Directory.rulesFor(g, e.getKey()).standing();
            Map<UUID, TermService.Worked> w = termService.work(e.getValue(), null, st);
            for (TermService.Worked x : w.values()) {
                for (TermService.Saved s : termService.save(x, amend)) out.add(new Saved(s.term(), s.created(), s.gpaBefore(), s.cgpaBefore()));
            }
        }
        return out;
    }

    private List<Notifier.ToStudent> releasedMessages(StudentRef st, SemesterItem sem, Term t) {
        if (st == null) return List.of();
        List<Notifier.ToStudent> out = new ArrayList<>();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("semesterLabel", Directory.label(sem));
        v.put("gpa", Labels.gpa(t.getGpa()));
        v.put("cgpa", Labels.gpa(t.getCgpa()));
        out.add(new Notifier.ToStudent(st, "results.published", v, Notifier.studentLink(sem.id())));
        if (!"GOOD".equals(t.getStanding())) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("semesterLabel", Directory.label(sem));
            p.put("cgpa", Labels.gpa(t.getCgpa()));
            p.put("advice", "WITHDRAW".equals(t.getStanding())
                    ? "You have been on probation for consecutive semesters, so the university advises you to withdraw. Contact your study centre to talk it through."
                    : "Your study centre's counsellor can help you plan the next semester. Contact them this week.");
            out.add(new Notifier.ToStudent(st, "results.probation", p, Notifier.studentLink(sem.id())));
        }
        return out;
    }

    private Notifier.ToStudent heldMessage(StudentRef st, SemesterItem sem, Hold h) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("semesterLabel", Directory.label(sem));
        v.put("reason", h == null ? "at the university's request" : reasonText(h.getReason()));
        return new Notifier.ToStudent(st, "results.held", v, "/results");
    }

    static String reasonText(Hold.Reason r) {
        return r == Hold.Reason.CONDUCT ? "while a conduct case is open" : "at the university's request";
    }

    static String reasonLabel(Hold.Reason r) {
        return r == Hold.Reason.CONDUCT ? "Conduct case" : "University's request";
    }

    private void carryOvers(List<SheetRow> list, List<Sheet> sheetsList, String sessionName) {
        Map<UUID, Sheet> byId = sheetsList.stream().collect(Collectors.toMap(Sheet::getId, s -> s, (a, b) -> a));
        List<ResultCourse> items = new ArrayList<>();
        for (SheetRow r : list) {
            Sheet s = byId.get(r.getSheetId());
            if (s == null || r.getPoint() == null) continue;
            items.add(new ResultCourse(r.getStudentId(), s.getCourseId(), s.getCourseCode(), s.getCourseTitle(), s.getUnits(), s.getSemesterNumber(), r.getPoint() == 0));
        }
        peers.carryOvers(new FromResults(sessionName, items));
    }

    private static PublicationView view(Publication p, String message) {
        return new PublicationView(p.getId(), p.getStatus().name(), p.getScheduledFor(), Labels.at(p.getScheduledFor()), p.getPublishedAt(), p.getReleased(),
                p.getHeld(), p.getSheets(), message);
    }

    // ------------------------------------------------------------------ after a change (E-34)

    public record Effect(BigDecimal gpaBefore, BigDecimal gpaAfter, BigDecimal cgpaBefore, BigDecimal cgpaAfter) {}

    /** A change to a published sheet: her semesters worked out again, an amended statement, she is told, the portal and registration follow. */
    Effect afterChange(Sheet s, SheetRow r, ChangeRequest c) {
        if (s.getStatus() != Sheet.Status.PUBLISHED) return null;
        SemesterItem sem = directory.semester(s.getSemesterId());
        Optional<Term> before = terms.find(r.getStudentId(), s.getSemesterId());
        BigDecimal gpaBefore = before.map(Term::getGpa).orElse(null), cgpaBefore = before.map(Term::getCgpa).orElse(null);
        Map<UUID, StudentRef> roster = directory.roster();
        recompute(List.of(r.getStudentId()), roster, sem, true);
        Term after = terms.find(r.getStudentId(), s.getSemesterId()).orElse(null);
        if (after == null) return null;
        if ("RELEASED".equals(after.getStatus())) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("courseCode", s.getCourseCode());
            v.put("oldGrade", String.valueOf(c.getOldGrade()));
            v.put("newGrade", String.valueOf(r.getGrade()));
            v.put("gpaBefore", Labels.gpa(gpaBefore));
            v.put("gpaAfter", Labels.gpa(after.getGpa()));
            v.put("cgpaBefore", Labels.gpa(cgpaBefore));
            v.put("cgpaAfter", Labels.gpa(after.getCgpa()));
            v.put("semesterLabel", Directory.label(sem));
            v.put("reason", c.getReason());
            notifier.toStudents(List.of(new Notifier.ToStudent(roster.get(r.getStudentId()), "results.changed", v, Notifier.studentLink(sem.id()))));
            sync.batch(sem.id(), "CHANGE", s.getCourseCode() + " change · " + r.getMatricNumber(), List.of(r));
            carryOvers(List.of(r), List.of(s), s.getSessionName());
        }
        return new Effect(gpaBefore, after.getGpa(), cgpaBefore, after.getCgpa());
    }

    // ------------------------------------------------------------------ holds (RS-15b, RS-15g)

    @Transactional(readOnly = true)
    public HoldList holds(CurrentUser cu, UUID semesterId) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY, Role.MANAGEMENT);
        SemesterItem sem = directory.require(semesterId);
        Map<UUID, StudentRef> roster = directory.roster();
        return new HoldList(holds.forSemester(sem.id()).stream().map(h -> holdView(h, roster.get(h.getStudentId()))).toList());
    }

    /**
     * RS-15g: find a student of this university to hold, by matric number or name (the people who place holds; read only). Searches the
     * same student list a hold is checked against, so a student found here can be held. Minimal fields; at most 20.
     */
    @Transactional(readOnly = true)
    public StudentHits findStudents(CurrentUser cu, String q, UUID semesterId, Integer size) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY);
        String needle = q == null ? "" : q.trim();
        if (needle.length() < 2) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Type at least 2 letters of the name or matric number.",
                    Map.of("q", "Type at least 2 letters of the name or matric number."));
        }
        int limit = size == null ? 8 : Math.max(1, Math.min(20, size));
        SemesterItem sem = semesterId == null ? null : directory.require(semesterId);
        List<StudentRef> found = match(directory.roster().values(), needle, limit);
        return new StudentHits(found.stream().map(st -> new StudentHit(st.id(), st.matricNumber(), st.fullName(), st.centreName(), st.programmeCode(), st.level(),
                sem != null && holds.active(st.id(), sem.id()).isPresent())).toList());
    }

    /**
     * Matric number (spaces and case ignored; an exact match first) or name (every word of the search in the name, any order). Sorted by
     * an exact matric number first, then by matric number.
     */
    static List<StudentRef> match(Collection<StudentRef> roster, String q, int limit) {
        String m = SheetService.norm(q);
        List<String> words = Arrays.stream(q.toLowerCase(Locale.ROOT).split("\\s+")).filter(w -> !w.isBlank()).toList();
        return roster.stream().filter(st -> {
                    String matric = SheetService.norm(st.matricNumber());
                    String name = st.fullName() == null ? "" : st.fullName().toLowerCase(Locale.ROOT);
                    return (!matric.isEmpty() && matric.contains(m)) || (!words.isEmpty() && words.stream().allMatch(name::contains));
                })
                .sorted(Comparator.<StudentRef>comparingInt(st -> SheetService.norm(st.matricNumber()).equals(m) ? 0 : 1)
                        .thenComparing(st -> st.matricNumber() == null ? "" : st.matricNumber()))
                .limit(limit).toList();
    }

    @Transactional
    public HoldView hold(CurrentUser cu, HoldIn in) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY);
        String reason = in.reason() == null ? "" : in.reason().trim().toUpperCase(Locale.ROOT);
        if (!reason.equals("CONDUCT") && !reason.equals("UNIVERSITY")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "no_fee_holds", "Results are held only for a conduct case or at the university's request, never for fees.",
                    Map.of("reason", "Choose a conduct case or the university's request."));
        }
        String note = in.note() == null ? "" : in.note().trim();
        if (note.length() < 3 || note.length() > 500) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Add a note (3 to 500 characters), for example the case number.", Map.of("note", "Add a note (3 to 500 characters), for example the case number."));
        SemesterItem sem = directory.require(in.semesterId());
        Map<UUID, StudentRef> roster = directory.roster();
        StudentRef st = in.studentId() == null ? null : roster.get(in.studentId());
        if (st == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a student.", Map.of("studentId", "Choose a student."));
        if (holds.active(st.id(), sem.id()).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "already_held", st.fullName() + "'s results are already held for " + Directory.label(sem) + ".");
        AuditService.Actor actor = access.actor(cu);
        Hold h = new Hold();
        h.setId(UUID.randomUUID());
        h.setStudentId(st.id());
        h.setSemesterId(sem.id());
        h.setReason(Hold.Reason.valueOf(reason));
        h.setNote(note);
        h.setStatus(Hold.Status.ACTIVE);
        h.setCreatedByName(actor.name());
        h.setCreatedAt(clock.instant());
        holds.saveAndFlush(h);
        terms.find(st.id(), sem.id()).ifPresent(t -> {
            if ("RELEASED".equals(t.getStatus())) {
                t.setStatus("HELD");
                terms.save(t);
                notifier.toStudents(List.of(heldMessage(st, sem, h)));
            }
        });
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_HELD", "hold", h.getId(),
                actor.name() + " held " + st.fullName() + "'s " + Directory.label(sem) + " results (" + reasonLabel(h.getReason()) + ": " + note + ")", null,
                Map.of("semesterId", sem.id().toString(), "studentId", st.id().toString(), "reason", reason)));
        return holdView(h, st);
    }

    @Transactional
    public HoldView release(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY);
        Hold h = holds.findInTenant(id).orElseThrow(ApiException::notFound);
        if (h.getStatus() != Hold.Status.ACTIVE) throw new ApiException(HttpStatus.CONFLICT, "not_held", "These results are already released.");
        AuditService.Actor actor = access.actor(cu);
        h.setStatus(Hold.Status.RELEASED);
        h.setReleasedByName(actor.name());
        h.setReleasedAt(clock.instant());
        holds.saveAndFlush(h);
        Map<UUID, StudentRef> roster = directory.roster();
        StudentRef st = roster.get(h.getStudentId());
        SemesterItem sem = directory.semester(h.getSemesterId());
        if (terms.find(h.getStudentId(), h.getSemesterId()).isPresent()) {
            recompute(List.of(h.getStudentId()), roster, sem, false);
            Term t = terms.find(h.getStudentId(), h.getSemesterId()).orElseThrow();
            notifier.toStudents(releasedMessages(st, sem, t));
            t.setToldAt(clock.instant());
            terms.save(t);
            List<Sheet> pub = sheets.forSemester(sem.id()).stream().filter(s -> s.getStatus() == Sheet.Status.PUBLISHED).toList();
            Set<UUID> pubIds = pub.stream().map(Sheet::getId).collect(Collectors.toSet());
            List<SheetRow> mine = rows.forStudent(h.getStudentId()).stream().filter(r -> pubIds.contains(r.getSheetId())).toList();
            carryOvers(mine, pub, sem.sessionName());
            if (!mine.isEmpty()) sync.batch(sem.id(), "RELEASE", "Released · " + (st == null ? "" : st.matricNumber()), mine);
        }
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_RELEASED", "hold", h.getId(),
                actor.name() + " released " + (st == null ? "a student" : st.fullName()) + "'s " + Directory.label(sem) + " results", null,
                Map.of("semesterId", sem.id().toString(), "studentId", h.getStudentId().toString())));
        return holdView(h, st);
    }

    static HoldView holdView(Hold h, StudentRef st) {
        return new HoldView(h.getId(), new StudentBrief(h.getStudentId(), st == null ? null : st.matricNumber(), st == null ? null : st.fullName()),
                st == null ? null : st.centreName(), h.getSemesterId(), h.getReason().name(), reasonLabel(h.getReason()), h.getNote(), h.getCreatedAt(),
                h.getCreatedByName(), h.getStatus().name(), h.getReleasedAt(), h.getReleasedByName());
    }
}
