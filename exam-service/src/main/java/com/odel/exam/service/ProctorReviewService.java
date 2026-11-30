package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.features.FeatureSwitches;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ExamDtos.SemesterRef;
import com.odel.exam.dto.PeerDtos.Message;
import com.odel.exam.dto.PeerDtos.SemesterItem;
import com.odel.exam.dto.PeerDtos.TaughtCourse;
import com.odel.exam.dto.ProctorDtos.Check;
import com.odel.exam.dto.ProctorDtos.Decision;
import com.odel.exam.dto.ProctorDtos.DecisionIn;
import com.odel.exam.dto.ProctorDtos.OnlineExamRow;
import com.odel.exam.dto.ProctorDtos.OnlineExams;
import com.odel.exam.dto.ProctorDtos.OutcomeIn;
import com.odel.exam.dto.ProctorDtos.Photo;
import com.odel.exam.dto.ProctorDtos.Queue;
import com.odel.exam.dto.ProctorDtos.QueueRow;
import com.odel.exam.dto.ProctorDtos.SittingDetail;
import com.odel.exam.dto.ProctorDtos.StudentRef;
import com.odel.exam.dto.ProctorDtos.TimelineItem;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.OnlineSitting;
import com.odel.exam.entity.ProctorEvent;
import com.odel.exam.entity.ProctorSnapshot;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.OnlineSittingRepository;
import com.odel.exam.repository.ProctorEventRepository;
import com.odel.exam.repository.ProctorSnapshotRepository;
import com.odel.exam.service.AccessService.Level;
import com.odel.exam.service.FlagRules.Flag;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The exam officer's proctoring review (PR-01 queue with an exam picker, PR-02 one sitting's timeline of photos and events, PR-02b the
 * decision, PR-04 the panel outcome for a referred sitting). Only the course's exam officer or the ODeL admin decides; the director and
 * management read; a referred sitting's result is held from results until the panel's outcome.
 */
@Service
public class ProctorReviewService {
    private final ExamRepository exams;
    private final OnlineSittingRepository sittings;
    private final ProctorEventRepository events;
    private final ProctorSnapshotRepository snapshots;
    private final ExamSetupService setup;
    private final Directory directory;
    private final AccessService access;
    private final FeatureSwitches features;
    private final StorageService storage;
    private final PeerClient peers;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ProctorReviewService(ExamRepository exams, OnlineSittingRepository sittings, ProctorEventRepository events, ProctorSnapshotRepository snapshots,
                                ExamSetupService setup, Directory directory, AccessService access, FeatureSwitches features, StorageService storage,
                                PeerClient peers, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.exams = exams;
        this.sittings = sittings;
        this.events = events;
        this.snapshots = snapshots;
        this.setup = setup;
        this.directory = directory;
        this.access = access;
        this.features = features;
        this.storage = storage;
        this.peers = peers;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** PR-01 exam picker (backlog B11): the caller's online exams this semester with sittings, flagged and reviewed counts. */
    public OnlineExams exams(CurrentUser cu, UUID semesterId) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        access.requireStaff(cu);
        SemesterItem semester = directory.pick(semesterId);
        if (semester == null) {
            return new OnlineExams(null, List.of());
        }
        Map<UUID, TaughtCourse> taught = new HashMap<>();
        for (TaughtCourse course : directory.taught(semester.sessionId())) {
            taught.put(course.course().id(), course);
        }
        List<Exam> mine = new ArrayList<>();
        for (Exam exam : exams.allOnlineForSemester(semester.id())) {
            TaughtCourse course = taught.get(exam.getCourseId());
            if (course != null && access.sees(cu, course)) {
                mine.add(exam);
            }
        }
        Map<UUID, long[]> counts = counts(mine);
        List<OnlineExamRow> rows = new ArrayList<>();
        for (Exam exam : mine) {
            rows.add(row(exam, counts.get(exam.getId())));
        }
        return new OnlineExams(new SemesterRef(semester.id(), Directory.semesterLabel(semester)), rows);
    }

    /** PR-01: one exam's sittings by filter (TO_REVIEW by default), the most flags first, with a search on name or matric number. */
    public Queue queue(CurrentUser cu, UUID examId, String filter, String q, int page, int size) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        ExamSetupService.Ctx ctx = setup.ctx(cu, examId);
        Exam exam = onlineExam(ctx.exam());
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        String pattern = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        List<OnlineSitting.Review> reviews = reviews(filter);
        Page<OnlineSitting> found = sittings.queue(exam.getId(), reviews, pattern, PageRequest.of(pageNumber, pageSize));
        List<QueueRow> rows = new ArrayList<>();
        for (OnlineSitting sitting : found.getContent()) {
            rows.add(queueRow(sitting));
        }
        Map<UUID, long[]> counts = counts(List.of(exam));
        String showing = "Showing " + rows.size() + " of " + found.getTotalElements();
        return new Queue(row(exam, counts.get(exam.getId())), rows, pageNumber, pageSize, found.getTotalElements(), showing);
    }

    static List<OnlineSitting.Review> reviews(String filter) {
        String wanted = filter == null || filter.isBlank() ? "TO_REVIEW" : filter.trim().toUpperCase(Locale.ROOT);
        switch (wanted) {
            case "TO_REVIEW":
                return List.of(OnlineSitting.Review.PENDING);
            case "REVIEWED":
                return List.of(OnlineSitting.Review.CLEARED, OnlineSitting.Review.REFERRED);
            case "REFERRED":
                return List.of(OnlineSitting.Review.REFERRED);
            case "FLAGGED":
                return List.of(OnlineSitting.Review.PENDING, OnlineSitting.Review.CLEARED, OnlineSitting.Review.REFERRED);
            case "ALL":
                return List.of(OnlineSitting.Review.values());
            default:
                throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a filter.",
                        Map.of("filter", "Use TO_REVIEW, FLAGGED, REVIEWED, REFERRED or ALL."));
        }
    }

    /** PR-02: one sitting's check, consent, timeline of events and photos (links for 10 minutes), flags and decisions. */
    public SittingDetail sitting(CurrentUser cu, UUID sittingId) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        OnlineSitting sitting = find(sittingId);
        ExamSetupService.Ctx ctx = setup.ctx(cu, sitting.getExamId());
        return detail(ctx, sitting);
    }

    /** PR-02b: cleared or referred, with a note (audited); the student is told. Only the exam officer of the course or the ODeL admin. */
    public SittingDetail decide(CurrentUser cu, UUID sittingId, DecisionIn in) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        OnlineSitting sitting = find(sittingId);
        ExamSetupService.Ctx ctx = setup.ctx(cu, sitting.getExamId());
        requireExamOfficer(ctx);
        String decision = in == null || in.decision() == null ? "" : in.decision().trim().toUpperCase(Locale.ROOT);
        if (!decision.equals("CLEARED") && !decision.equals("REFERRED")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose cleared or refer.", Map.of("decision", "Use CLEARED or REFERRED."));
        }
        String note = note(in.note());
        if (sitting.getReview() != OnlineSitting.Review.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "already_decided", "This sitting is not waiting for a review.");
        }
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        OnlineSitting saved = tx.execute(status -> {
            OnlineSitting row = find(sittingId);
            if (row.getReview() != OnlineSitting.Review.PENDING) {
                throw new ApiException(HttpStatus.CONFLICT, "already_decided", "This sitting is not waiting for a review.");
            }
            row.setReview(OnlineSitting.Review.valueOf(decision));
            row.setReviewNote(note);
            row.setReviewedByName(actor.name());
            row.setReviewedAt(now);
            row.setUpdatedAt(now);
            sittings.save(row);
            String label = decision.equals("CLEARED") ? "Cleared" : "Referred to the exam misconduct panel";
            event(row, "REVIEWED", label + " by " + actor.name() + ": " + note, now);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "PROCTORING_REVIEWED", "online_sitting", row.getId(),
                    label + ": " + row.getFullName() + "'s " + ctx.exam().getCourseCode() + " online exam", Map.of("review", "PENDING"),
                    Map.of("review", decision, "note", note, "examId", row.getExamId().toString(), "studentId", row.getStudentId().toString())));
            return row;
        });
        tellStudent(ctx.exam(), saved, decision.equals("CLEARED") ? "Released for marking" : "Referred to the exam misconduct panel", note);
        return detail(ctx, saved);
    }

    /** PR-04b: the panel's outcome for a referred sitting: cleared (the score stands) or a zero (audited); the student is told. */
    public SittingDetail outcome(CurrentUser cu, UUID sittingId, OutcomeIn in) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        OnlineSitting sitting = find(sittingId);
        ExamSetupService.Ctx ctx = setup.ctx(cu, sitting.getExamId());
        requireExamOfficer(ctx);
        String outcome = in == null || in.outcome() == null ? "" : in.outcome().trim().toUpperCase(Locale.ROOT);
        if (!outcome.equals("CLEARED") && !outcome.equals("MARK_ZERO")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the panel's outcome.", Map.of("outcome", "Use CLEARED or MARK_ZERO."));
        }
        String note = note(in.note());
        if (sitting.getReview() != OnlineSitting.Review.REFERRED || sitting.getOutcome() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "not_referred", "Only a referred sitting without an outcome can get the panel's outcome.");
        }
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        OnlineSitting saved = tx.execute(status -> {
            OnlineSitting row = find(sittingId);
            row.setOutcome(OnlineSitting.Outcome.valueOf(outcome));
            row.setOutcomeNote(note);
            row.setOutcomeByName(actor.name());
            row.setOutcomeAt(now);
            row.setUpdatedAt(now);
            sittings.save(row);
            String label = outcome.equals("CLEARED") ? "Panel cleared the student" : "Panel recorded a zero";
            event(row, "OUTCOME", label + ": " + note, now);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "PROCTORING_PANEL_OUTCOME", "online_sitting", row.getId(),
                    label + " for " + row.getFullName() + "'s " + ctx.exam().getCourseCode() + " online exam", Map.of("review", "REFERRED"),
                    Map.of("outcome", outcome, "note", note, "examId", row.getExamId().toString(), "studentId", row.getStudentId().toString())));
            return row;
        });
        String label = outcome.equals("CLEARED") ? "The panel cleared you · released for marking" : "The panel recorded a zero for this exam";
        tellStudent(ctx.exam(), saved, label, note);
        return detail(ctx, saved);
    }

    /** Deciding is the exam officer's: a lecturer is told who decides, read-only staff are read-only. */
    static void requireExamOfficer(ExamSetupService.Ctx ctx) {
        if (ctx.level() == Level.MANAGE) {
            return;
        }
        if (ctx.level() == Level.READ) {
            throw AccessService.readOnly();
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "not_exam_officer", "Only the exam officer of " + ctx.exam().getCourseCode()
                + " (or the ODeL admin) decides on a flagged sitting.");
    }

    static String note(String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.length() < 5) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write a short note for the record.",
                    Map.of("note", "Write what you saw (at least 5 characters)."));
        }
        if (trimmed.length() > 1000) {
            return trimmed.substring(0, 1000);
        }
        return trimmed;
    }

    // ------------------------------------------------------------------ views

    private SittingDetail detail(ExamSetupService.Ctx ctx, OnlineSitting sitting) {
        Exam exam = ctx.exam();
        List<TimelineItem> timeline = new ArrayList<>();
        for (ProctorEvent event : events.forSitting(sitting.getId())) {
            timeline.add(new TimelineItem(event.getAt(), event.getKind(), eventLabel(event.getKind()), event.getDetail()));
        }
        Duration ttl = Duration.ofMinutes(10);
        List<Photo> photos = new ArrayList<>();
        for (ProctorSnapshot photo : snapshots.forSitting(sitting.getId())) {
            String url = photo.getDeletedAt() == null ? storage.presignGet(photo.getFileKey(), ttl) : null;
            photos.add(new Photo(photo.getId(), photo.getTakenAt(), photo.getSizeBytes(), url));
        }
        Check check = new Check(sitting.isCameraOk(), sitting.getBrowser(), sitting.isBrowserOk(), sitting.getScreenWidth(), sitting.getScreenHeight(),
                sitting.getCheckedAt());
        CourseView course = new CourseView(exam.getCourseId(), exam.getCourseCode(), exam.getCourseTitle());
        boolean manager = ctx.level() == Level.MANAGE;
        return new SittingDetail(
                sitting.getId(),
                exam.getId(),
                course,
                student(sitting),
                sitting.getStatus().name(),
                check,
                sitting.getConsentAt(),
                sitting.getStartedAt(),
                sitting.getEndsAt(),
                sitting.getSubmittedAt(),
                sitting.getSubmitReason(),
                sitting.getWarnings(),
                sitting.getTabSwitches(),
                sitting.getOtherDevices(),
                sitting.getSnapshots(),
                JsonText.list(sitting.getFlags(), Flag.class),
                review(sitting),
                outcome(sitting),
                timeline,
                photos,
                manager && sitting.getReview() == OnlineSitting.Review.PENDING,
                manager && sitting.getReview() == OnlineSitting.Review.REFERRED && sitting.getOutcome() == null);
    }

    static Decision review(OnlineSitting sitting) {
        String label = reviewLabel(sitting.getReview());
        return new Decision(sitting.getReview().name(), label, sitting.getReviewNote(), sitting.getReviewedByName(), sitting.getReviewedAt());
    }

    static Decision outcome(OnlineSitting sitting) {
        if (sitting.getOutcome() == null) {
            return null;
        }
        String label = sitting.getOutcome() == OnlineSitting.Outcome.CLEARED ? "Cleared by the panel" : "Zero recorded by the panel";
        return new Decision(sitting.getOutcome().name(), label, sitting.getOutcomeNote(), sitting.getOutcomeByName(), sitting.getOutcomeAt());
    }

    static String reviewLabel(OnlineSitting.Review review) {
        switch (review) {
            case PENDING:
                return "To review";
            case CLEARED:
                return "Cleared";
            case REFERRED:
                return "Referred to the panel";
            default:
                return "Not flagged";
        }
    }

    static String eventLabel(String kind) {
        switch (kind) {
            case "CHECK":
                return "Camera and browser checked";
            case "CONSENT":
                return "Agreed to the camera rules";
            case "STARTED":
                return "Started";
            case "RESUMED":
                return "Came back";
            case "TAB_SWITCH":
                return "Switched tab";
            case "BLUR":
                return "Left the exam window";
            case "COPY":
                return "Copied text";
            case "PASTE":
                return "Pasted text";
            case "FULLSCREEN_EXIT":
                return "Left full screen";
            case "OFFLINE":
                return "Connection lost";
            case "ONLINE":
                return "Connection back";
            case "OTHER_DEVICE":
                return "Another device";
            case "SUBMITTED":
                return "Submitted";
            case "AUTO_SUBMITTED":
                return "Submitted automatically";
            case "FLAGGED":
                return "Flagged";
            case "REVIEWED":
                return "Reviewed";
            case "OUTCOME":
                return "Panel outcome";
            default:
                return kind;
        }
    }

    private QueueRow queueRow(OnlineSitting sitting) {
        return new QueueRow(
                sitting.getId(),
                student(sitting),
                sitting.getStartedAt(),
                sitting.getSubmittedAt(),
                sitting.getSubmitReason(),
                sitting.getWarnings(),
                sitting.getTabSwitches(),
                sitting.getSnapshots(),
                JsonText.list(sitting.getFlags(), Flag.class),
                sitting.getReview().name(),
                reviewLabel(sitting.getReview()));
    }

    static StudentRef student(OnlineSitting sitting) {
        return new StudentRef(sitting.getStudentId(), sitting.getMatricNumber(), sitting.getFullName(), sitting.getCentreName());
    }

    private OnlineExamRow row(Exam exam, long[] count) {
        long[] numbers = count == null ? new long[5] : count;
        CourseView course = new CourseView(exam.getCourseId(), exam.getCourseCode(), exam.getCourseTitle());
        long reviewed = numbers[3] + numbers[4];
        String reviewedLabel = reviewed + " sittings reviewed · " + numbers[2] + " to review";
        return new OnlineExamRow(
                exam.getId(),
                course,
                exam.getTitle(),
                exam.getOpensAt(),
                Labels.window(exam.getOpensAt(), exam.getClosesAt()),
                numbers[0],
                numbers[1],
                numbers[2],
                numbers[3],
                numbers[4],
                reviewedLabel);
    }

    /** By exam: sittings, submitted, to review, cleared, referred (one query). */
    private Map<UUID, long[]> counts(List<Exam> list) {
        Map<UUID, long[]> out = new HashMap<>();
        if (list.isEmpty()) {
            return out;
        }
        List<UUID> ids = new ArrayList<>();
        for (Exam exam : list) {
            ids.add(exam.getId());
        }
        for (Object[] row : sittings.counts(ids)) {
            long[] numbers = new long[5];
            for (int i = 0; i < 5; i++) {
                numbers[i] = ((Number) row[i + 1]).longValue();
            }
            out.put((UUID) row[0], numbers);
        }
        return out;
    }

    private static Exam onlineExam(Exam exam) {
        if (!exam.isOnlineProctored()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_online", "This exam is not sat online.");
        }
        return exam;
    }

    private OnlineSitting find(UUID sittingId) {
        return sittings.findInTenant(sittingId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that sitting."));
    }

    private void event(OnlineSitting sitting, String kind, String detail, Instant at) {
        ProctorEvent event = new ProctorEvent();
        event.setId(UUID.randomUUID());
        event.setSittingId(sitting.getId());
        event.setKind(kind);
        event.setDetail(detail.length() > 500 ? detail.substring(0, 500) : detail);
        event.setAt(at);
        events.save(event);
    }

    /** PX-07 by email and bell (exam.review_decided); a failure is logged by the client, never fatal. */
    private void tellStudent(Exam exam, OnlineSitting sitting, String decision, String note) {
        String email = null;
        try {
            com.odel.exam.dto.PeerDtos.StudentRef record = peers.studentByUser(sitting.getUserId());
            email = record == null ? null : record.email();
        } catch (RuntimeException ignored) {
            // The bell item still goes; the email needs the address.
        }
        String link = "/exams/online/" + exam.getId();
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("name", sitting.getFullName());
        vars.put("course", exam.getCourseCode() + " · " + exam.getCourseTitle());
        vars.put("decision", decision);
        vars.put("note", note);
        vars.put("url", peers.portal() + link);
        peers.sendAll(List.of(new Message(sitting.getUserId(), email, "exam.review_decided", vars, link, peers.look())));
    }
}
