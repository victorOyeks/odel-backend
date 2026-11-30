package com.odel.academic.service;

import com.odel.academic.client.PaymentsClient;
import com.odel.academic.dto.CloseDtos.*;
import com.odel.academic.dto.SessionDtos.Registration;
import com.odel.academic.dto.SessionDtos.SemesterIn;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * B11: open the 2nd semester once the 1st is closed: its dates, its registration window and its fee (per semester, defaulting to the
 * 1st semester's). Registration then opens on its own, with each student's carry-overs for the semester already on her list.
 */
@Service
public class SemesterOpenService {
    private static final Logger log = LoggerFactory.getLogger(SemesterOpenService.class);
    private final SemesterRepository semesters;
    private final SessionRepository sessions;
    private final PaymentsClient payments;
    private final CloseNotifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SemesterOpenService(SemesterRepository semesters, SessionRepository sessions, PaymentsClient payments, CloseNotifier notifier,
                               AuditService audit, TransactionTemplate tx, Clock clock) {
        this.semesters = semesters;
        this.sessions = sessions;
        this.payments = payments;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** The form: the semester's dates and window as they are, its fee and the 1st semester's, and whether it can be opened now. */
    public OpenView form(UUID semesterId) {
        SemesterCloseService.Loaded loaded = load(semesterId);
        Semester previous = first(loaded);
        FeeView fee = feeOf(semesterId);
        FeeView previousFee = null;
        if (previous != null) {
            previousFee = feeOf(previous.getId());
        }
        return view(loaded, previous, fee, previousFee);
    }

    /** Saves the dates and window, sets the fee (default: the 1st semester's), audits and tells the students when registration opens. */
    public OpenView open(UUID semesterId, OpenIn in, AuditService.Actor actor) {
        SemesterCloseService.Loaded loaded = load(semesterId);
        String problem = whyNot(loaded);
        if (problem != null) {
            throw new ApiException(HttpStatus.CONFLICT, "cannot_open", problem);
        }
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "confirm_needed", "Tick the box to confirm the dates and the fee.",
                    Map.of("confirm", "Tick the box to confirm."));
        }
        Semester previous = first(loaded);
        checkDates(loaded, previous, in);
        BigDecimal amount = in.fee();
        if (amount == null) {
            amount = previousAmount(previous);
        }
        SemesterFee fee = payments.setFee(semesterId, amount, actor.name());
        Semester saved = saveDates(semesterId, in, actor);
        SemesterCloseService.Loaded after = load(saved.getId());
        String label = SemesterCloseService.label(after);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "SEMESTER_OPENED", "semester", semesterId,
                actor.name() + " opened " + label + ": registration " + SessionDates.range(saved.getRegOpensOn(), saved.getRegClosesOn(), true)
                        + ", fee " + fee.amountLabel(), null, Map.of("fee", fee.amount())));
        notifier.semesterOpened(notifier.people(), label, SessionDates.DAY.format(saved.getRegOpensOn()),
                SessionDates.DAY.format(saved.getRegClosesOn()), fee.amountLabel());
        FeeView feeView = new FeeView(fee.amount(), fee.amountLabel());
        return view(after, previous, feeView, feeOf(previous.getId()));
    }

    // ---------------------------------------------------------------- steps

    private SemesterCloseService.Loaded load(UUID semesterId) {
        return tx.execute(status -> {
            Semester semester = semesters.findById(semesterId).orElseThrow(ApiException::notFound);
            AcademicSession session = sessions.findById(semester.getSessionId()).orElseThrow(ApiException::notFound);
            return new SemesterCloseService.Loaded(session, semester, semesters.findBySessionIdOrderByNumber(session.getId()));
        });
    }

    private static Semester first(SemesterCloseService.Loaded loaded) {
        for (Semester semester : loaded.sessionSemesters()) {
            if (semester.getNumber() == 1) {
                return semester;
            }
        }
        return null;
    }

    /** Null when the semester can be opened: the active session's 2nd semester, still open, after the 1st is closed. */
    static String whyNot(SemesterCloseService.Loaded loaded) {
        Semester semester = loaded.semester();
        if (semester.getNumber() != 2) {
            return "Only the 2nd semester is opened here. A new session's 1st semester opens with Start the next session.";
        }
        if (loaded.session().getStatus() != AcademicSession.Status.ACTIVE) {
            return loaded.session().getName() + " is not the active session.";
        }
        if (semester.closed()) {
            return SemesterCloseService.label(loaded) + " is already closed.";
        }
        Semester previous = first(loaded);
        if (previous == null || !previous.closed()) {
            return "Close the 1st semester of " + loaded.session().getName() + " before opening the 2nd.";
        }
        return null;
    }

    /** The same date rules as Sessions & semesters, with the 2nd semester's window required; field names without the list prefix. */
    private void checkDates(SemesterCloseService.Loaded loaded, Semester previous, OpenIn in) {
        Registration registration = null;
        if (in.registration() != null) {
            registration = new Registration(in.registration().opensOn(), in.registration().closesOn(), in.registration().lateClosesOn());
        }
        SemesterIn firstIn = new SemesterIn(1, previous.getStartsOn(), previous.getEndsOn(), null);
        SemesterIn secondIn = new SemesterIn(2, in.startsOn(), in.endsOn(), registration);
        Map<String, String> problems = SessionDates.check(loaded.session().getName(), List.of(firstIn, secondIn), true);
        Map<String, String> fields = new LinkedHashMap<>();
        for (Map.Entry<String, String> problem : problems.entrySet()) {
            fields.put(problem.getKey().replace("semesters[1].", ""), problem.getValue());
        }
        if (registration == null || registration.opensOn() == null) {
            fields.putIfAbsent("registration.opensOn", "Choose when registration opens.");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", fields.values().iterator().next(), fields);
        }
        checkOverlap(loaded.session(), previous, in);
    }

    private void checkOverlap(AcademicSession session, Semester previous, OpenIn in) {
        List<AcademicSession> others = tx.execute(status -> sessions.findAll());
        for (AcademicSession other : others) {
            if (other.getId().equals(session.getId())) {
                continue;
            }
            if (SessionDates.overlap(previous.getStartsOn(), in.endsOn(), other.getStartsOn(), other.getEndsOn())) {
                String message = "These dates overlap " + other.getName() + ". Change the dates so sessions follow one another.";
                throw new ApiException(HttpStatus.CONFLICT, "overlap", message);
            }
        }
    }

    private Semester saveDates(UUID semesterId, OpenIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        return tx.execute(status -> {
            Semester semester = semesters.lockById(semesterId).orElseThrow(ApiException::notFound);
            semester.setStartsOn(in.startsOn());
            semester.setEndsOn(in.endsOn());
            semester.setRegOpensOn(in.registration().opensOn());
            semester.setRegClosesOn(in.registration().closesOn());
            semester.setLateRegClosesOn(in.registration().lateClosesOn());
            semester.setOpenedAt(now);
            semester.setOpenedByName(actor.name());
            semesters.save(semester);
            AcademicSession session = sessions.findById(semester.getSessionId()).orElseThrow();
            if (session.getEndsOn() == null || in.endsOn().isAfter(session.getEndsOn())) {
                session.setEndsOn(in.endsOn());
            }
            session.setUpdatedAt(now);
            sessions.save(session);
            return semester;
        });
    }

    /** The 1st semester's fee: the default for the 2nd. */
    private BigDecimal previousAmount(Semester previous) {
        FeeView previousFee = feeOf(previous.getId());
        if (previousFee == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable", "Part of the platform is restarting. Try again in a minute.");
        }
        return previousFee.amount();
    }

    private FeeView feeOf(UUID semesterId) {
        try {
            SemesterFee fee = payments.fee(semesterId);
            return new FeeView(fee.amount(), fee.amountLabel());
        } catch (RuntimeException e) {
            log.warn("Semester fee unavailable: {}", e.getMessage());
            return null;
        }
    }

    private static OpenView view(SemesterCloseService.Loaded loaded, Semester previous, FeeView fee, FeeView previousFee) {
        Semester semester = loaded.semester();
        RegistrationIn registration = null;
        if (semester.getRegOpensOn() != null) {
            registration = new RegistrationIn(semester.getRegOpensOn(), semester.getRegClosesOn(), semester.getLateRegClosesOn());
        }
        SemesterRef previousRef = null;
        if (previous != null) {
            previousRef = SemesterCloseService.ref(new SemesterCloseService.Loaded(loaded.session(), previous, loaded.sessionSemesters()));
        }
        String reason = whyNot(loaded);
        return new OpenView(
                SemesterCloseService.ref(loaded),
                previousRef,
                registration,
                fee,
                previousFee,
                reason == null,
                reason,
                semester.getOpenedAt(),
                semester.getOpenedByName());
    }
}
