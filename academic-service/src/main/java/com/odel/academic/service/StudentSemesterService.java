package com.odel.academic.service;

import com.odel.academic.client.PaymentsClient;
import com.odel.academic.client.ResultsClient;
import com.odel.academic.client.StudentsClient;
import com.odel.academic.dto.CloseDtos.*;
import com.odel.academic.dto.StudentSemesterDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Semester;
import com.odel.academic.repository.SemesterRepository;
import com.odel.academic.repository.SessionRepository;
import com.odel.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;

/**
 * B11: the student's "Semester closed" card: GPA and CGPA of the closed semester, carry-overs, standing, the next registration date
 * and fee; for a graduate, the congratulations and her statements.
 */
@Service
public class StudentSemesterService {
    private static final Logger log = LoggerFactory.getLogger(StudentSemesterService.class);
    private final SemesterRepository semesters;
    private final SessionRepository sessions;
    private final StudentsClient students;
    private final ResultsClient results;
    private final PaymentsClient payments;
    private final TransactionTemplate tx;

    public StudentSemesterService(SemesterRepository semesters, SessionRepository sessions, StudentsClient students, ResultsClient results,
                                  PaymentsClient payments, TransactionTemplate tx) {
        this.semesters = semesters;
        this.sessions = sessions;
        this.students = students;
        this.results = results;
        this.payments = payments;
        this.tx = tx;
    }

    /** The card for the signed-in student. */
    public SemesterCard card(UUID userId) {
        StudentRef student = me(userId);
        StudentResults studentResults = studentResults(student.id());
        if ("GRADUATED".equals(student.status())) {
            return graduatedCard(student, studentResults);
        }
        Optional<SemesterCloseService.Loaded> lastClosed = lastClosed();
        if (lastClosed.isEmpty()) {
            return new SemesterCard("NONE", student.status(), null, null, List.of(), nextRegistration(), null, null);
        }
        SemesterCloseService.Loaded loaded = lastClosed.get();
        CardResults cardResults = cardResults(studentResults, loaded.semester().getId());
        List<String> carryOvers = List.of();
        if (studentResults != null && studentResults.carryOvers() != null) {
            carryOvers = studentResults.carryOvers();
        }
        NextRegistration next = nextRegistration();
        String message = SemesterCloseService.label(loaded) + " is closed. " + nextMessage(next);
        return new SemesterCard("CLOSED", student.status(), SemesterCloseService.ref(loaded), cardResults, carryOvers, next, null, message);
    }

    private StudentRef me(UUID userId) {
        try {
            return students.byUser(userId);
        } catch (ApiException e) {
            if (e.status() == HttpStatus.NOT_FOUND) {
                throw new ApiException(HttpStatus.NOT_FOUND, "no_student_record", "We could not find your student record. Contact your study centre.");
            }
            throw e;
        }
    }

    private StudentResults studentResults(UUID studentId) {
        try {
            return results.student(studentId);
        } catch (RuntimeException e) {
            log.warn("Results unavailable: {}", e.getMessage());
            return null;
        }
    }

    private SemesterCard graduatedCard(StudentRef student, StudentResults studentResults) {
        String statementPath = null;
        TermBrief latest = latestReleased(studentResults);
        if (latest != null) {
            statementPath = "/api/v1/results/me/semesters/" + latest.semesterId() + "/statement.pdf";
        }
        String message = "Congratulations, " + student.firstName() + ": you have met the requirements of " + student.programmeName()
                + ". Your results and statements stay here for you to download.";
        Graduated graduated = new Graduated(student.programmeName(), message, statementPath, "/results/progress");
        CardResults cardResults = null;
        if (latest != null) {
            cardResults = new CardResults(latest.semesterId(), latest.gpa(), latest.cgpa(), latest.standing(), standingLabel(latest.standing()));
        }
        return new SemesterCard("GRADUATED", student.status(), null, cardResults, List.of(), null, graduated, message);
    }

    static TermBrief latestReleased(StudentResults studentResults) {
        if (studentResults == null || studentResults.terms() == null) {
            return null;
        }
        TermBrief latest = null;
        for (TermBrief term : studentResults.terms()) {
            if ("RELEASED".equals(term.status())) {
                latest = term;
            }
        }
        return latest;
    }

    private CardResults cardResults(StudentResults studentResults, UUID semesterId) {
        if (studentResults == null || studentResults.terms() == null) {
            return null;
        }
        for (TermBrief term : studentResults.terms()) {
            if (term.semesterId().equals(semesterId)) {
                return new CardResults(semesterId, term.gpa(), term.cgpa(), term.standing(), standingLabel(term.standing()));
            }
        }
        return null;
    }

    static String standingLabel(String standing) {
        if ("PROBATION".equals(standing)) {
            return "On probation";
        }
        if ("WITHDRAW".equals(standing)) {
            return "Advised to withdraw";
        }
        return "Good standing";
    }

    /** The newest closed semester of any session, with its session. */
    private Optional<SemesterCloseService.Loaded> lastClosed() {
        return tx.execute(status -> {
            List<Semester> closed = semesters.closedNewestFirst();
            if (closed.isEmpty()) {
                return Optional.empty();
            }
            Semester semester = closed.get(0);
            AcademicSession session = sessions.findById(semester.getSessionId()).orElseThrow();
            List<Semester> sessionSemesters = semesters.findBySessionIdOrderByNumber(session.getId());
            return Optional.of(new SemesterCloseService.Loaded(session, semester, sessionSemesters));
        });
    }

    /** The active session's first open semester with a registration window, and its fee; null when none is set yet. */
    private NextRegistration nextRegistration() {
        Optional<SemesterCloseService.Loaded> next = tx.execute(status -> {
            Optional<AcademicSession> active = sessions.findFirstByStatus(AcademicSession.Status.ACTIVE);
            if (active.isEmpty()) {
                return Optional.empty();
            }
            List<Semester> sessionSemesters = semesters.findBySessionIdOrderByNumber(active.get().getId());
            for (Semester semester : sessionSemesters) {
                if (!semester.closed() && semester.getRegOpensOn() != null) {
                    return Optional.of(new SemesterCloseService.Loaded(active.get(), semester, sessionSemesters));
                }
            }
            return Optional.empty();
        });
        if (next.isEmpty()) {
            return null;
        }
        Semester semester = next.get().semester();
        BigDecimal fee = null;
        String feeLabel = null;
        try {
            SemesterFee semesterFee = payments.fee(semester.getId());
            fee = semesterFee.amount();
            feeLabel = semesterFee.amountLabel();
        } catch (RuntimeException e) {
            log.warn("Semester fee unavailable: {}", e.getMessage());
        }
        return new NextRegistration(SemesterCloseService.ref(next.get()), semester.getRegOpensOn(), semester.getRegClosesOn(), fee, feeLabel);
    }

    private static String nextMessage(NextRegistration next) {
        if (next == null) {
            return "We will tell you when the next registration opens.";
        }
        String message = "Registration for " + next.semester().label() + " opens on " + SessionDates.DAY.format(next.opensOn());
        if (next.feeLabel() != null) {
            message = message + "; the platform fee is " + next.feeLabel();
        }
        return message + ".";
    }
}
