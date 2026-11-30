package com.odel.academic.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.academic.client.ExamClient;
import com.odel.academic.client.RegistrationClient;
import com.odel.academic.client.ResultsClient;
import com.odel.academic.client.TeachingClient;
import com.odel.academic.dto.CloseDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Semester;
import com.odel.academic.repository.SemesterRepository;
import com.odel.academic.repository.SessionRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * B11: close a semester. The checklist (results published, exams finished, nothing waiting for approval; warnings for Incomplete
 * grades, unpaid fees and classes after the close), a preview of what the close does, and the close itself: content archived,
 * classes and tutorials after the close cancelled, carry-overs opened (failed and still-Incomplete courses), the semester CLOSED
 * (registrations frozen), audited, and students and staff told. Every step can run twice; a second close answers already_closed.
 */
@Service
public class SemesterCloseService {
    private static final Logger log = LoggerFactory.getLogger(SemesterCloseService.class);
    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private final SemesterRepository semesters;
    private final SessionRepository sessions;
    private final RegistrationClient registration;
    private final ResultsClient results;
    private final ExamClient exams;
    private final TeachingClient teaching;
    private final CloseNotifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;

    public SemesterCloseService(SemesterRepository semesters, SessionRepository sessions, RegistrationClient registration, ResultsClient results,
                                ExamClient exams, TeachingClient teaching, CloseNotifier notifier, AuditService audit, TransactionTemplate tx,
                                ObjectMapper json, Clock clock) {
        this.semesters = semesters;
        this.sessions = sessions;
        this.registration = registration;
        this.results = results;
        this.exams = exams;
        this.teaching = teaching;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    /** The close checklist (GET close-check): every item with its state, count, message, link and list. */
    public CloseCheck check(UUID semesterId) {
        Loaded loaded = load(semesterId);
        List<CheckItem> items = List.of();
        if (!loaded.semester().closed()) {
            items = CloseChecklist.items(facts(loaded));
        }
        int blocking = CloseChecklist.count(items, CloseChecklist.BLOCKING);
        int warnings = CloseChecklist.count(items, CloseChecklist.WARNING);
        boolean canClose = !loaded.semester().closed() && blocking == 0;
        return new CloseCheck(ref(loaded), canClose, blocking, warnings, items);
    }

    /**
     * Preview (what the close will do, with counts) or the close itself. A closed semester answers already_closed either way; the close
     * needs confirm and no blocking item (409 not_ready with the blocking items).
     */
    public CloseResult close(UUID semesterId, boolean preview, CloseIn in, AuditService.Actor actor) {
        Loaded loaded = load(semesterId);
        if (loaded.semester().closed()) {
            return alreadyClosed(loaded);
        }
        boolean confirmed = in != null && Boolean.TRUE.equals(in.confirm());
        if (!preview && !confirmed) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "confirm_needed", "Tick the box to confirm you want to close " + label(loaded) + ".",
                    Map.of("confirm", "Tick the box to confirm."));
        }
        CloseChecklist.Facts facts = facts(loaded);
        List<CheckItem> blocking = CloseChecklist.blocking(CloseChecklist.items(facts));
        CloseNotifier.People people = notifier.people();
        if (preview) {
            Effects planned = CloseChecklist.planned(facts, people.students().size(), people.staff().size());
            return new CloseResult("preview", ref(loaded), blocking.isEmpty(), blocking, planned, previewMessage(loaded, blocking));
        }
        if (!blocking.isEmpty()) {
            throw notReady(blocking);
        }
        Instant closedAt = clock.instant();
        Effects done = applyEffects(loaded, facts, closedAt, actor, people);
        Semester closed = markClosed(semesterId, closedAt, actor, done);
        if (closed == null) {
            return alreadyClosed(load(semesterId));
        }
        Loaded after = new Loaded(loaded.session(), closed, loaded.sessionSemesters());
        tell(after, done, people);
        return new CloseResult("closed", ref(after), false, List.of(), done, label(after) + " is closed.");
    }

    /** The read-only notice staff see after a close: the newest closed semester of the active session, or none. */
    public CloseNotice notice() {
        Optional<AcademicSession> active = sessions.findFirstByStatus(AcademicSession.Status.ACTIVE);
        if (active.isEmpty()) {
            return new CloseNotice(null, null);
        }
        for (Semester semester : semesters.closedNewestFirst()) {
            if (semester.getSessionId().equals(active.get().getId())) {
                Loaded loaded = new Loaded(active.get(), semester, semesters.findBySessionIdOrderByNumber(active.get().getId()));
                String message = label(loaded) + " was closed on " + day(semester.getClosedAt()) + " by " + semester.getClosedByName()
                        + ". Its registrations are frozen and its course content is read-only.";
                return new CloseNotice(ref(loaded), message);
            }
        }
        return new CloseNotice(null, null);
    }

    // ---------------------------------------------------------------- the semester and its facts

    record Loaded(AcademicSession session, Semester semester, List<Semester> sessionSemesters) {}

    private Loaded load(UUID semesterId) {
        return tx.execute(status -> {
            Semester semester = semesters.findById(semesterId).orElseThrow(ApiException::notFound);
            AcademicSession session = sessions.findById(semester.getSessionId()).orElseThrow(ApiException::notFound);
            List<Semester> sessionSemesters = semesters.findBySessionIdOrderByNumber(session.getId());
            return new Loaded(session, semester, sessionSemesters);
        });
    }

    /** Asks every service what the checklist needs (no transaction is open); a service that does not answer leaves its part null. */
    private CloseChecklist.Facts facts(Loaded loaded) {
        UUID semesterId = loaded.semester().getId();
        Instant now = clock.instant();
        RegistrationClose registrationClose = null;
        ResultsClose resultsClose = null;
        Exams semesterExams = null;
        Unsynced unsynced = null;
        LiveUpcoming live = null;
        TutorialsUpcoming tutorials = null;
        try {
            registrationClose = registration.closeData(semesterId);
        } catch (RuntimeException e) {
            log.warn("Registration close data unavailable: {}", e.getMessage());
        }
        try {
            resultsClose = results.closeData(semesterId);
        } catch (RuntimeException e) {
            log.warn("Results close data unavailable: {}", e.getMessage());
        }
        try {
            semesterExams = exams.exams(semesterId);
            unsynced = exams.unsynced();
        } catch (RuntimeException e) {
            log.warn("Exams unavailable: {}", e.getMessage());
        }
        try {
            live = teaching.liveUpcoming(semesterId, now);
        } catch (RuntimeException e) {
            log.warn("Live classes unavailable: {}", e.getMessage());
        }
        try {
            tutorials = teaching.tutorialsUpcoming(semesterId, now);
        } catch (RuntimeException e) {
            log.warn("Tutorials unavailable: {}", e.getMessage());
        }
        return new CloseChecklist.Facts(
                semesterId,
                orderProblem(loaded),
                registrationClose,
                resultsClose,
                semesterExams,
                unsynced,
                live,
                tutorials,
                LocalDate.ofInstant(now, LAGOS));
    }

    /** Only the active session's semesters close, the 1st before the 2nd. */
    static String orderProblem(Loaded loaded) {
        if (loaded.session().getStatus() != AcademicSession.Status.ACTIVE) {
            return loaded.session().getName() + " is not the active session, so its semesters cannot be closed.";
        }
        if (loaded.semester().getNumber() == 2) {
            for (Semester other : loaded.sessionSemesters()) {
                if (other.getNumber() == 1 && !other.closed()) {
                    return "Close the 1st semester of " + loaded.session().getName() + " first.";
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- the close

    /** Each effect can run again safely: archived courses stay archived, cancelled classes stay cancelled, open carry-overs stay open. */
    private Effects applyEffects(Loaded loaded, CloseChecklist.Facts facts, Instant closedAt, AuditService.Actor actor, CloseNotifier.People people) {
        UUID semesterId = loaded.semester().getId();
        String reason = label(loaded) + " is closed.";
        TeachingClient.Archived archived = teaching.archiveContent(semesterId);
        TeachingClient.Cancelled live = teaching.cancelLiveClasses(semesterId, closedAt, reason, actor.name());
        TeachingClient.Cancelled tutorials = teaching.cancelTutorials(semesterId, closedAt, reason);
        List<Outcome> outcomes = facts.results().outcomes();
        registration.openCarryOvers(loaded.session().getName(), carryItems(outcomes));
        return CloseChecklist.effects(
                facts.registration().registered(),
                archived.archived(),
                live.cancelled(),
                tutorials.cancelled(),
                outcomes,
                people.students().size(),
                people.staff().size());
    }

    /** Every failed or still-Incomplete course of every student, for registration's carry-overs. */
    static List<RegistrationClient.CarryItem> carryItems(List<Outcome> outcomes) {
        List<RegistrationClient.CarryItem> items = new ArrayList<>();
        for (Outcome outcome : outcomes) {
            for (CarryCourse course : outcome.carryOvers()) {
                items.add(RegistrationClient.item(outcome.studentId(), course));
            }
        }
        return items;
    }

    /** Marks the semester CLOSED and audits it; null when someone else closed it in the meantime. */
    private Semester markClosed(UUID semesterId, Instant closedAt, AuditService.Actor actor, Effects done) {
        String summary = toJson(done);
        return tx.execute(status -> {
            Semester semester = semesters.lockById(semesterId).orElseThrow(ApiException::notFound);
            if (semester.closed()) {
                return null;
            }
            semester.setStatus(Semester.Status.CLOSED);
            semester.setClosedAt(closedAt);
            semester.setClosedBy(actor.userId());
            semester.setClosedByName(actor.name());
            semester.setCloseSummary(summary);
            semesters.save(semester);
            AcademicSession session = sessions.findById(semester.getSessionId()).orElseThrow();
            String what = actor.name() + " closed " + session.getName() + " · " + SemesterDirectory.name(semester.getNumber());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "SEMESTER_CLOSED", "semester", semesterId, what, null, done));
            return semester;
        });
    }

    private void tell(Loaded loaded, Effects done, CloseNotifier.People people) {
        String cancelledNote = "";
        if (done.liveClassesCancelled() + done.tutorialsCancelled() > 0) {
            cancelledNote = "Live classes and centre tutorials that were planned after " + day(loaded.semester().getClosedAt()) + " are cancelled.";
        }
        notifier.semesterClosed(people, label(loaded), day(loaded.semester().getClosedAt()), loaded.semester().getClosedByName(), cancelledNote,
                nextStep(loaded));
    }

    /** What students do next, for the message and the card. */
    static String nextStep(Loaded loaded) {
        if (loaded.semester().getNumber() == 2) {
            return "We will tell you when registration for the next session opens.";
        }
        for (Semester other : loaded.sessionSemesters()) {
            if (other.getNumber() == 2 && other.getRegOpensOn() != null) {
                return "Registration for the 2nd semester opens on " + SessionDates.DAY.format(other.getRegOpensOn()) + ".";
            }
        }
        return "We will tell you when registration for the 2nd semester opens.";
    }

    // ---------------------------------------------------------------- answers

    private CloseResult alreadyClosed(Loaded loaded) {
        Semester semester = loaded.semester();
        Effects done = null;
        if (semester.getCloseSummary() != null) {
            done = fromJson(semester.getCloseSummary());
        }
        String message = label(loaded) + " was already closed on " + day(semester.getClosedAt()) + " by " + semester.getClosedByName() + ".";
        return new CloseResult("already_closed", ref(loaded), false, List.of(), done, message);
    }

    private static String previewMessage(Loaded loaded, List<CheckItem> blocking) {
        if (blocking.isEmpty()) {
            return "Ready to close " + label(loaded) + ".";
        }
        return CloseChecklist.plural(blocking.size(), "thing must", "things must") + " be done before " + label(loaded) + " can close.";
    }

    private static ApiException notReady(List<CheckItem> blocking) {
        List<String> titles = new ArrayList<>();
        for (CheckItem item : blocking) {
            titles.add(item.title());
        }
        String message = "The semester cannot close yet: " + String.join(", ", titles) + ". Open the checklist to see what to do.";
        return new ApiException(HttpStatus.CONFLICT, "not_ready", message, null, Map.of("items", blocking));
    }

    static SemesterRef ref(Loaded loaded) {
        AcademicSession session = loaded.session();
        Semester semester = loaded.semester();
        return new SemesterRef(
                semester.getId(),
                session.getId(),
                session.getName(),
                semester.getNumber(),
                label(loaded),
                semester.getStatus().name(),
                semester.getStartsOn(),
                semester.getEndsOn(),
                semester.getClosedAt(),
                semester.getClosedByName());
    }

    /** "2026/2027 · 1st semester". */
    static String label(Loaded loaded) {
        return loaded.session().getName() + " · " + SemesterDirectory.name(loaded.semester().getNumber());
    }

    static String day(Instant at) {
        if (at == null) {
            return "";
        }
        return SessionDates.DAY.format(LocalDate.ofInstant(at, LAGOS));
    }

    private String toJson(Effects effects) {
        try {
            return json.writeValueAsString(effects);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Effects fromJson(String text) {
        try {
            return json.readValue(text, Effects.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
