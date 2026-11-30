package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.MarkingDtos.*;
import com.odel.assessment.dto.PeerDtos.CourseStudent;
import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Extension;
import com.odel.assessment.entity.Submission;
import com.odel.assessment.repository.AssessmentRepository;
import com.odel.assessment.repository.ExtensionRepository;
import com.odel.assessment.repository.SubmissionRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

/**
 * More time for one student (MK-04, MK-04b): the lecturer approves a request, approves another date, declines, or grants without a
 * request. The new date can be at most 7 days after the day it is decided (D8-fixed B18). Work already handed in before the new date
 * is no longer late.
 */
@Service
public class ExtensionService {
    static final int MAX_DAYS_AFTER_DECISION = 7;
    private final AssessmentRepository assessments;
    private final ExtensionRepository extensions;
    private final SubmissionRepository submissions;
    private final CourseAccess access;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ExtensionService(AssessmentRepository assessments, ExtensionRepository extensions, SubmissionRepository submissions, CourseAccess access,
                            PeerClient peers, Notifier notifier, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.extensions = extensions;
        this.submissions = submissions;
        this.access = access;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** Requests and decisions for one assignment, newest first. */
    public ExtensionList list(CurrentUser cu, UUID assessmentId) {
        Assessment assignment = assignment(assessmentId);
        access.seat(cu, assignment.getCourseId());
        List<ExtensionView> items = new ArrayList<>();
        for (Extension extension : extensions.forAssessment(assessmentId)) {
            items.add(view(extension));
        }
        return new ExtensionList(items);
    }

    /** The lecturer gives a student more time without a request. */
    public ExtensionView grant(CurrentUser cu, UUID assessmentId, GrantIn in) {
        Assessment assignment = assignment(assessmentId);
        CourseAccess.requireLecturer(access.seat(cu, assignment.getCourseId()));
        if (in == null || in.studentId() == null) {
            throw ApiException.badRequest("invalid", "Choose the student.");
        }
        CourseStudent student = classMember(assignment, in.studentId());
        checkNewDate(in.newDueAt());
        AuditService.Actor actor = access.actor(cu);
        Extension saved = tx.execute(status -> {
            Extension extension = new Extension();
            extension.setId(UUID.randomUUID());
            extension.setAssessmentId(assignment.getId());
            extension.setStudentId(student.studentId());
            extension.setUserId(student.userId());
            extension.setMatricNumber(student.matricNumber());
            extension.setFullName(student.fullName());
            extension.setReason(in.reason() == null || in.reason().isBlank() ? "Granted by the lecturer" : in.reason().trim());
            extension.setAskedAt(clock.instant());
            approve(extension, in.newDueAt(), null, actor);
            extensions.save(extension);
            clearLateFlag(extension);
            recordDecision(actor, assignment, extension);
            return extension;
        });
        tellStudent(assignment, saved);
        return view(saved);
    }

    /** Approve the date asked for, approve another date, or decline (with a note). */
    public ExtensionView decide(CurrentUser cu, UUID extensionId, DecideIn in) {
        Extension found = extensions.findInTenant(extensionId).orElseThrow(ApiException::notFound);
        Assessment assignment = assignment(found.getAssessmentId());
        CourseAccess.requireLecturer(access.seat(cu, assignment.getCourseId()));
        if (found.getStatus() != Extension.Status.REQUESTED) {
            throw new ApiException(HttpStatus.CONFLICT, "already_decided", "This request was already answered.");
        }
        String decision = in == null || in.decision() == null ? "" : in.decision().trim().toUpperCase(Locale.ROOT);
        Instant newDue = null;
        if (decision.equals("APPROVE")) {
            newDue = endOfDay(found.getAskedFor());
            if (newDue == null) {
                throw ApiException.badRequest("invalid", "No date was asked for: approve another date instead.");
            }
        } else if (decision.equals("APPROVE_OTHER_DATE")) {
            newDue = in.newDueAt();
        } else if (!decision.equals("DECLINE")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Approve, approve another date, or decline.", Map.of("decision", "Choose an answer."));
        }
        if (newDue != null) {
            checkNewDate(newDue);
        }
        AuditService.Actor actor = access.actor(cu);
        Instant chosenDue = newDue;
        String note = in.note() == null ? null : in.note().trim();
        Extension saved = tx.execute(status -> {
            Extension extension = extensions.findInTenant(extensionId).orElseThrow(ApiException::notFound);
            if (chosenDue == null) {
                extension.setStatus(Extension.Status.DECLINED);
                extension.setDecidedByName(actor.name());
                extension.setDecidedAt(clock.instant());
                extension.setNote(note);
            } else {
                approve(extension, chosenDue, note, actor);
            }
            extensions.save(extension);
            clearLateFlag(extension);
            recordDecision(actor, assignment, extension);
            return extension;
        });
        tellStudent(assignment, saved);
        return view(saved);
    }

    private void approve(Extension extension, Instant newDue, String note, AuditService.Actor actor) {
        extension.setStatus(Extension.Status.APPROVED);
        extension.setNewDueAt(newDue);
        extension.setDecidedByName(actor.name());
        extension.setDecidedAt(clock.instant());
        extension.setNote(note);
    }

    /** The new date: in the future and at most 7 days from today (Lagos). */
    void checkNewDate(Instant newDue) {
        if (newDue == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the new date.", Map.of("newDueAt", "Choose the new date."));
        }
        LocalDate latest = LocalDate.now(clock.withZone(Labels.LAGOS)).plusDays(MAX_DAYS_AFTER_DECISION);
        if (newDue.atZone(Labels.LAGOS).toLocalDate().isAfter(latest)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "too_late", "Choose a date up to " + Labels.day(latest) + ".",
                    Map.of("newDueAt", "Choose a date up to " + Labels.day(latest) + "."));
        }
        if (!newDue.isAfter(clock.instant())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a date in the future.", Map.of("newDueAt", "Choose a date in the future."));
        }
    }

    /** Work handed in before the new date is on time. */
    private void clearLateFlag(Extension extension) {
        if (extension.getStatus() != Extension.Status.APPROVED) {
            return;
        }
        Optional<Submission> submission = submissions.forStudent(extension.getAssessmentId(), extension.getStudentId());
        if (submission.isPresent() && submission.get().isLate() && !submission.get().getSubmittedAt().isAfter(extension.getNewDueAt())) {
            submission.get().setLate(false);
            submissions.save(submission.get());
        }
    }

    private void recordDecision(AuditService.Actor actor, Assessment assignment, Extension extension) {
        String outcome = extension.getStatus() == Extension.Status.APPROVED ? "gave " + extension.getFullName() + " until " + Labels.at(extension.getNewDueAt())
                : "declined " + extension.getFullName() + "'s request";
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_EXTENSION_DECIDED", "extension", extension.getId(),
                actor.name() + " " + outcome + " for " + assignment.getCourseCode() + " " + assignment.getTitle(), null,
                Map.of("status", extension.getStatus().name())));
    }

    private void tellStudent(Assessment assignment, Extension extension) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("courseCode", assignment.getCourseCode());
        vars.put("title", assignment.getTitle());
        if (extension.getStatus() == Extension.Status.APPROVED) {
            vars.put("outcome", "You have more time: hand in by " + Labels.at(extension.getNewDueAt()) + ".");
        } else {
            vars.put("outcome", "Your request for more time was not approved. Hand in as soon as you can.");
        }
        vars.put("note", extension.getNote() == null ? "" : extension.getNote());
        notifier.toStudents(List.of(new Notifier.ToStudent(extension.getStudentId(), extension.getUserId(), "assessment.extension_decided", vars,
                Notifier.studentLink(assignment.getId()))));
    }

    private CourseStudent classMember(Assessment assignment, UUID studentId) {
        for (CourseStudent student : peers.classList(assignment.getCourseId(), assignment.getSemesterId())) {
            if (student.studentId().equals(studentId)) {
                return student;
            }
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "not_registered", "That student is not registered for " + assignment.getCourseCode() + ".");
    }

    private static Instant endOfDay(LocalDate date) {
        if (date == null) {
            return null;
        }
        return date.atTime(23, 59).atZone(Labels.LAGOS).toInstant();
    }

    private Assessment assignment(UUID id) {
        Assessment assessment = assessments.findInTenant(id).orElseThrow(ApiException::notFound);
        if (assessment.isQuiz()) {
            throw ApiException.notFound();
        }
        return assessment;
    }

    private static ExtensionView view(Extension extension) {
        StudentRef student = new StudentRef(extension.getStudentId(), extension.getMatricNumber(), extension.getFullName(), null);
        return new ExtensionView(extension.getId(), student, extension.getReason(), extension.getAskedFor(), extension.getAskedAt(),
                extension.getStatus().name(), extension.getNewDueAt(), Labels.at(extension.getNewDueAt()), extension.getDecidedByName(), extension.getNote());
    }
}
