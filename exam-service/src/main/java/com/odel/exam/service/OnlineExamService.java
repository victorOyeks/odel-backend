package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.features.FeatureSwitches;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ExamDtos.PaperView;
import com.odel.exam.dto.MarkingDtos.SubmissionIn;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.dto.PeerDtos.RegisteredCourse;
import com.odel.exam.dto.PeerDtos.SemesterItem;
import com.odel.exam.dto.PeerDtos.StudentCourses;
import com.odel.exam.dto.PeerDtos.StudentRef;
import com.odel.exam.dto.ProctorDtos.AnswersIn;
import com.odel.exam.dto.ProctorDtos.CheckIn;
import com.odel.exam.dto.ProctorDtos.ConsentIn;
import com.odel.exam.dto.ProctorDtos.EventIn;
import com.odel.exam.dto.ProctorDtos.MyExam;
import com.odel.exam.dto.ProctorDtos.MyExams;
import com.odel.exam.dto.ProctorDtos.MySitting;
import com.odel.exam.dto.ProctorDtos.Saved;
import com.odel.exam.dto.ProctorDtos.SnapshotIn;
import com.odel.exam.dto.ProctorDtos.SnapshotLink;
import com.odel.exam.dto.ProctorDtos.SnapshotLinkIn;
import com.odel.exam.dto.ProctorDtos.StartIn;
import com.odel.exam.dto.ProctorDtos.Started;
import com.odel.exam.dto.ProctorDtos.Warning;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.OnlineSitting;
import com.odel.exam.entity.ProctorEvent;
import com.odel.exam.entity.ProctorSnapshot;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.OnlineSittingRepository;
import com.odel.exam.repository.ProctorEventRepository;
import com.odel.exam.repository.ProctorSnapshotRepository;
import com.odel.exam.service.FlagRules.Flag;
import com.odel.exam.service.Model.Answer;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * The student's online proctored exam (PX-01 … PX-07): the camera and browser check, consent, start or resume on one device, answers
 * kept as she goes, webcam photos (uploaded straight to storage, size-capped), tab-switch, blur and copy warnings, and submission (by
 * her, when time is up, or after the last warning). On submission the answers go to marking as a CBT script would, and the flag rules
 * decide whether the exam officer must review the sitting first.
 */
@Service
public class OnlineExamService {
    /** Answers saved up to this long after the end still count (a slow phone network). */
    static final Duration GRACE = Duration.ofSeconds(30);
    static final Set<String> WARNING_EVENTS = Set.of("TAB_SWITCH", "BLUR", "COPY", "PASTE");
    static final Set<String> NOTED_EVENTS = Set.of("OFFLINE", "ONLINE", "FULLSCREEN_EXIT");
    static final Set<String> PHOTO_TYPES = Set.of("image/jpeg", "image/webp", "image/png");

    private final ExamRepository exams;
    private final OnlineSittingRepository sittings;
    private final ProctorEventRepository events;
    private final ProctorSnapshotRepository snapshots;
    private final PaperService papers;
    private final SubmissionService submissions;
    private final Directory directory;
    private final PeerClient peers;
    private final FeatureSwitches features;
    private final StorageService storage;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OnlineExamService(ExamRepository exams, OnlineSittingRepository sittings, ProctorEventRepository events, ProctorSnapshotRepository snapshots,
                             PaperService papers, SubmissionService submissions, Directory directory, PeerClient peers, FeatureSwitches features,
                             StorageService storage, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.exams = exams;
        this.sittings = sittings;
        this.events = events;
        this.snapshots = snapshots;
        this.papers = papers;
        this.submissions = submissions;
        this.directory = directory;
        this.peers = peers;
        this.features = features;
        this.storage = storage;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lists

    /** Her online exams this semester (the courses she is registered for), with the next step for each. */
    public MyExams myExams(CurrentUser cu) {
        StudentRef student = me(cu);
        SemesterItem semester = directory.pick(null);
        if (semester == null) {
            return new MyExams(List.of());
        }
        StudentCourses registered = peers.registeredCourses(student.id(), semester.id());
        Set<UUID> courseIds = new HashSet<>();
        if (registered != null && registered.courses() != null) {
            for (RegisteredCourse course : registered.courses()) {
                courseIds.add(course.courseId());
            }
        }
        List<Exam> mine = new ArrayList<>();
        for (Exam exam : exams.onlineForSemester(semester.id())) {
            if (courseIds.contains(exam.getCourseId())) {
                mine.add(exam);
            }
        }
        Map<UUID, OnlineSitting> byExam = new HashMap<>();
        if (!mine.isEmpty()) {
            List<UUID> examIds = new ArrayList<>();
            for (Exam exam : mine) {
                examIds.add(exam.getId());
            }
            for (OnlineSitting sitting : sittings.forStudent(student.id(), examIds)) {
                byExam.put(sitting.getExamId(), sitting);
            }
        }
        Instant now = clock.instant();
        List<MyExam> items = new ArrayList<>();
        for (Exam exam : mine) {
            items.add(myExam(exam, byExam.get(exam.getId()), now));
        }
        return new MyExams(items);
    }

    /** PX-01 entry: one online exam with her next step. */
    public MyExam exam(CurrentUser cu, UUID examId) {
        StudentRef student = me(cu);
        Exam exam = onlineExam(examId);
        onClassList(exam, student);
        OnlineSitting sitting = sittings.find(exam.getId(), student.id()).orElse(null);
        return myExam(exam, sitting, clock.instant());
    }

    // ------------------------------------------------------------------ PX-01 check, PX-02 consent

    /** PX-01: camera, browser and screen, recorded. A blocked camera or an old browser stops her here with what to do. */
    public MyExam check(CurrentUser cu, UUID examId, CheckIn in) {
        StudentRef student = me(cu);
        Exam exam = onlineExam(examId);
        CourseStudent listed = onClassList(exam, student);
        if (in == null) {
            throw ApiException.badRequest("invalid", "Send the result of the check.");
        }
        boolean cameraOk = Boolean.TRUE.equals(in.cameraAllowed());
        boolean browserOk = !Boolean.FALSE.equals(in.browserSupported());
        Instant now = clock.instant();
        OnlineSitting sitting = tx.execute(status -> {
            OnlineSitting row = sittingFor(exam, student, listed, now);
            requireNotSubmitted(row, exam);
            row.setCameraOk(cameraOk);
            row.setBrowserOk(browserOk);
            row.setBrowser(trim(in.browser(), 200));
            row.setScreenWidth(in.screenWidth());
            row.setScreenHeight(in.screenHeight());
            row.setCheckedAt(now);
            row.setUpdatedAt(now);
            sittings.save(row);
            String detail = "Camera " + (cameraOk ? "allowed" : "blocked") + " · " + (in.browser() == null ? "browser not given" : trim(in.browser(), 120))
                    + " · screen " + in.screenWidth() + " × " + in.screenHeight();
            event(row, "CHECK", detail, now);
            return row;
        });
        if (!cameraOk) {
            throw new ApiException(HttpStatus.CONFLICT, "camera_blocked", "This exam needs your camera, and your browser blocked it. Click the camera "
                    + "icon in the address bar, choose Allow, then check again. If you cannot use a camera, ask the ODeL office for a seat at your centre.");
        }
        if (!browserOk) {
            throw new ApiException(HttpStatus.CONFLICT, "browser_not_supported", "Your browser is too old for this exam. Use a recent Chrome, Edge, "
                    + "Firefox or Safari, then check again.");
        }
        return myExam(exam, sitting, now);
    }

    /** PX-02: she agrees to the camera rules (recorded with the time). Disagreeing is refused with the way to a centre seat. */
    public MyExam consent(CurrentUser cu, UUID examId, ConsentIn in) {
        StudentRef student = me(cu);
        Exam exam = onlineExam(examId);
        onClassList(exam, student);
        if (in == null || !Boolean.TRUE.equals(in.agreed())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "consent_required", "To sit this exam from home you must agree to the camera rules. "
                    + "If you do not agree, ask the ODeL office for a seat at your centre.");
        }
        Instant now = clock.instant();
        OnlineSitting sitting = tx.execute(status -> {
            OnlineSitting row = sittings.find(exam.getId(), student.id()).orElse(null);
            requireChecked(row);
            requireNotSubmitted(row, exam);
            if (row.getConsentAt() == null) {
                row.setConsentAt(now);
                row.setUpdatedAt(now);
                sittings.save(row);
                event(row, "CONSENT", "Agreed to the camera rules", now);
            }
            return row;
        });
        return myExam(exam, sitting, now);
    }

    // ------------------------------------------------------------------ PX-04 start or resume

    /** Start, or resume on the same device. A second device is refused (and noted for the exam officer). */
    public Started start(CurrentUser cu, UUID examId, StartIn in) {
        features.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        StudentRef student = me(cu);
        Exam exam = onlineExam(examId);
        onClassList(exam, student);
        String deviceId = in == null ? null : trim(in.deviceId(), 100);
        if (deviceId == null || deviceId.isBlank()) {
            throw ApiException.badRequest("invalid", "deviceId is required (the web app makes one per browser).");
        }
        OnlineSitting sitting = sittings.find(exam.getId(), student.id()).orElse(null);
        requireChecked(sitting);
        if (sitting.getConsentAt() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "consent_required", "Agree to the camera rules first.");
        }
        requireNotSubmitted(sitting, exam);
        Instant now = clock.instant();
        if (sitting.getStatus() == OnlineSitting.Status.IN_PROGRESS) {
            return resume(exam, sitting, deviceId, now);
        }
        requireOpen(exam, now);
        PaperView paper = papers.candidatePaper(exam.getId(), student.id(), 0, sitting.getId());
        Instant endsAt = endsAt(exam, now);
        OnlineSitting started = tx.execute(status -> {
            lock(sitting.getId());
            OnlineSitting row = sittings.findInTenant(sitting.getId()).orElseThrow();
            if (row.getStatus() == OnlineSitting.Status.IN_PROGRESS) {
                return row;
            }
            row.setStatus(OnlineSitting.Status.IN_PROGRESS);
            row.setDeviceId(deviceId);
            row.setPaperId(paper.paperId());
            row.setStartedAt(now);
            row.setEndsAt(endsAt);
            row.setUpdatedAt(now);
            sittings.save(row);
            event(row, "STARTED", "Started on this device · ends " + Labels.at(endsAt), now);
            return row;
        });
        if (!deviceId.equals(started.getDeviceId())) {
            return resume(exam, started, deviceId, now);
        }
        return startedView(exam, started, paper, false, now);
    }

    private Started resume(Exam exam, OnlineSitting sitting, String deviceId, Instant now) {
        if (!deviceId.equals(sitting.getDeviceId())) {
            tx.executeWithoutResult(status -> {
                OnlineSitting row = sittings.findInTenant(sitting.getId()).orElseThrow();
                row.setOtherDevices(row.getOtherDevices() + 1);
                row.setUpdatedAt(now);
                sittings.save(row);
                event(row, "OTHER_DEVICE", "Tried to open the exam on another device", now);
            });
            throw new ApiException(HttpStatus.CONFLICT, "other_device", "This exam is already open on another device. Carry on there: you can "
                    + "sit it on one device only. This has been noted for the exam officer.");
        }
        if (timeIsUp(sitting, now)) {
            finish(sitting.getId(), "TIME_UP");
            throw timeUp();
        }
        PaperView paper = papers.candidatePaper(exam.getId(), sitting.getStudentId(), 0, sitting.getId());
        tx.executeWithoutResult(status -> event(sitting, "RESUMED", "Came back to the exam", now));
        return startedView(exam, sitting, paper, true, now);
    }

    private Started startedView(Exam exam, OnlineSitting sitting, PaperView paper, boolean resumed, Instant now) {
        List<Answer> answers = JsonText.list(sitting.getAnswers(), Answer.class);
        return new Started(
                mySitting(exam, sitting, now),
                paper.paperId(),
                exam.getDurationMinutes(),
                exam.getTotalMarks(),
                paper.sections(),
                paper.questions(),
                answers,
                exam.getSnapshotIntervalSeconds(),
                exam.getSnapshotMaxKb(),
                resumed);
    }

    // ------------------------------------------------------------------ during the exam

    /** Autosave: her answers so far replace the saved ones. After the time (and 30 seconds' grace) the exam is submitted instead. */
    public Saved saveAnswers(CurrentUser cu, UUID sittingId, AnswersIn in) {
        OnlineSitting sitting = mySittingInProgress(cu, sittingId);
        Instant now = clock.instant();
        if (timeIsUp(sitting, now)) {
            finish(sitting.getId(), "TIME_UP");
            throw timeUp();
        }
        List<Answer> answers = SubmissionService.canonical(in == null ? null : in.answers());
        if (answers.size() > 500) {
            throw ApiException.badRequest("invalid", "Too many answers.");
        }
        tx.executeWithoutResult(status -> {
            OnlineSitting row = sittings.findInTenant(sittingId).orElseThrow();
            row.setAnswers(JsonText.write(answers));
            row.setAnswersSavedAt(now);
            row.setUpdatedAt(now);
            sittings.save(row);
        });
        return new Saved(answers.size(), now, secondsLeft(sitting, now));
    }

    /** A signed link to upload one webcam photo straight to storage (never through the API). Too large → refused here already. */
    public SnapshotLink snapshotLink(CurrentUser cu, UUID sittingId, SnapshotLinkIn in) {
        OnlineSitting sitting = mySittingInProgress(cu, sittingId);
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        String type = in == null || in.contentType() == null ? "" : in.contentType().trim().toLowerCase();
        if (!PHOTO_TYPES.contains(type)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Send the photo as JPEG, WebP or PNG.",
                    Map.of("contentType", "Use image/jpeg, image/webp or image/png."));
        }
        if (in.size() == null || in.size() <= 0) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Give the photo's size.", Map.of("size", "Give the size in bytes."));
        }
        long maxBytes = exam.getSnapshotMaxKb() * 1024L;
        if (in.size() > maxBytes) {
            throw tooLarge(exam);
        }
        String extension = type.substring("image/".length()).replace("jpeg", "jpg");
        String key = snapshotPrefix(sitting) + "/" + UUID.randomUUID() + "." + extension;
        Duration ttl = Duration.ofMinutes(5);
        return new SnapshotLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", type), clock.instant().plus(ttl), exam.getSnapshotMaxKb());
    }

    /** After the upload: the photo is recorded with when it was taken. A file over the cap is deleted and refused. */
    public MySitting snapshot(CurrentUser cu, UUID sittingId, SnapshotIn in) {
        OnlineSitting sitting = mySittingInProgress(cu, sittingId);
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        String key = in == null || in.key() == null ? "" : in.key().trim();
        if (!key.startsWith(snapshotPrefix(sitting) + "/") || key.contains("..")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing", "We could not find that photo. Take it again.");
        }
        if (snapshots.existsByFileKey(key)) {
            return mySitting(exam, sitting, clock.instant());
        }
        OptionalLong size = storage.size(key);
        if (size.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing", "We could not find that photo. Take it again.");
        }
        if (size.getAsLong() > exam.getSnapshotMaxKb() * 1024L) {
            storage.delete(key);
            throw tooLarge(exam);
        }
        Instant now = clock.instant();
        Instant takenAt = takenAt(in.takenAt(), sitting.getStartedAt(), now);
        OnlineSitting updated = tx.execute(status -> {
            ProctorSnapshot photo = new ProctorSnapshot();
            photo.setId(UUID.randomUUID());
            photo.setSittingId(sitting.getId());
            photo.setExamId(sitting.getExamId());
            photo.setFileKey(key);
            photo.setSizeBytes(size.getAsLong());
            photo.setTakenAt(takenAt);
            photo.setReceivedAt(now);
            photo.setDeleteAfter(now.plus(Duration.ofDays(exam.getKeepSnapshotsDays())));
            snapshots.save(photo);
            OnlineSitting row = sittings.findInTenant(sitting.getId()).orElseThrow();
            row.setSnapshots(row.getSnapshots() + 1);
            if (row.getLastSnapshotAt() == null || takenAt.isAfter(row.getLastSnapshotAt())) {
                row.setLastSnapshotAt(takenAt);
            }
            row.setUpdatedAt(now);
            return sittings.save(row);
        });
        return mySitting(exam, updated, now);
    }

    /** Tab switch, blur, copy or paste: recorded and counted as a warning; the last warning submits the exam for review. */
    public Warning event(CurrentUser cu, UUID sittingId, EventIn in) {
        OnlineSitting sitting = mySittingInProgress(cu, sittingId);
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        String type = in == null || in.type() == null ? "" : in.type().trim().toUpperCase();
        boolean warning = WARNING_EVENTS.contains(type);
        if (!warning && !NOTED_EVENTS.contains(type)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Unknown event.",
                    Map.of("type", "Use TAB_SWITCH, BLUR, COPY, PASTE, FULLSCREEN_EXIT, OFFLINE or ONLINE."));
        }
        Instant now = clock.instant();
        OnlineSitting updated = tx.execute(status -> {
            lock(sittingId);
            OnlineSitting row = sittings.findInTenant(sittingId).orElseThrow();
            if (warning) {
                row.setWarnings(row.getWarnings() + 1);
            }
            if (type.equals("TAB_SWITCH")) {
                row.setTabSwitches(row.getTabSwitches() + 1);
            }
            row.setUpdatedAt(now);
            sittings.save(row);
            event(row, type, trim(in.detail(), 300), now);
            return row;
        });
        int max = exam.getMaxWarnings();
        int left = Math.max(0, max - updated.getWarnings());
        if (warning && left == 0) {
            finish(sittingId, "WARNINGS");
            return new Warning(updated.getWarnings(), max, 0, true, "You left the exam page " + updated.getWarnings()
                    + " times, so your exam was submitted for review. The exam officer will look at it and you will be told the outcome.");
        }
        String message = null;
        if (warning) {
            message = "Warning " + updated.getWarnings() + " of " + max + ": stay on the exam page. After " + max
                    + " warnings your exam is submitted for review.";
        }
        return new Warning(updated.getWarnings(), max, left, false, message);
    }

    /** PX-06: she submits (her last answers may come with it). */
    public MySitting submit(CurrentUser cu, UUID sittingId, AnswersIn in) {
        OnlineSitting sitting = mySitting(cu, sittingId);
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        if (sitting.getStatus() == OnlineSitting.Status.SUBMITTED) {
            return mySitting(exam, sitting, clock.instant());
        }
        if (sitting.getStatus() != OnlineSitting.Status.IN_PROGRESS) {
            throw new ApiException(HttpStatus.CONFLICT, "not_started", "You have not started this exam.");
        }
        Instant now = clock.instant();
        boolean inTime = !timeIsUp(sitting, now);
        if (in != null && in.answers() != null && inTime) {
            saveAnswers(cu, sittingId, in);
        }
        String reason = inTime ? "SUBMITTED" : "TIME_UP";
        OnlineSitting done = finish(sittingId, reason);
        return mySitting(exam, done, clock.instant());
    }

    /** Her sitting as it stands (PX-05 back after leaving, PX-06 submitted, PX-07 review result). */
    public MySitting sitting(CurrentUser cu, UUID sittingId) {
        OnlineSitting sitting = mySitting(cu, sittingId);
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        return mySitting(exam, sitting, clock.instant());
    }

    // ------------------------------------------------------------------ submission (her, the clock, the warnings, the job)

    /**
     * Hands the saved answers to marking (as a CBT script, idempotent by the sitting's id), then works out the flags: a flagged sitting
     * waits for the exam officer and its result is held until then. A sitting already submitted is returned as it is.
     */
    public OnlineSitting finish(UUID sittingId, String reason) {
        OnlineSitting sitting = sittings.findInTenant(sittingId).orElseThrow();
        if (sitting.getStatus() == OnlineSitting.Status.SUBMITTED) {
            return sitting;
        }
        Exam exam = exams.findInTenant(sitting.getExamId()).orElseThrow();
        Instant now = clock.instant();
        Instant submittedAt = now;
        if (reason.equals("TIME_UP") && sitting.getEndsAt() != null && sitting.getEndsAt().isBefore(now)) {
            submittedAt = sitting.getEndsAt();
        }
        List<Answer> answers = JsonText.list(sitting.getAnswers(), Answer.class);
        submissions.submit(new SubmissionIn(sitting.getId(), exam.getId(), sitting.getStudentId(), sitting.getPaperId(), submittedAt, false, reason, answers));
        Instant finalSubmittedAt = submittedAt;
        return tx.execute(status -> {
            lock(sittingId);
            OnlineSitting row = sittings.findInTenant(sittingId).orElseThrow();
            if (row.getStatus() == OnlineSitting.Status.SUBMITTED) {
                return row;
            }
            List<Flag> flags = flags(exam, row, finalSubmittedAt, reason);
            row.setStatus(OnlineSitting.Status.SUBMITTED);
            row.setSubmittedAt(finalSubmittedAt);
            row.setSubmitReason(reason);
            row.setFlags(JsonText.write(flags));
            row.setFlagCount(flags.size());
            if (flags.isEmpty()) {
                row.setReview(OnlineSitting.Review.NONE);
            } else {
                row.setReview(OnlineSitting.Review.PENDING);
            }
            row.setUpdatedAt(now);
            sittings.save(row);
            event(row, reason.equals("SUBMITTED") ? "SUBMITTED" : "AUTO_SUBMITTED", submitLabel(reason), now);
            // Flags are raised by the submission, so they come just after it on the timeline
            // (the same timestamp would leave their order to chance).
            Instant flaggedAt = now.plusMillis(1);
            for (Flag flag : flags) {
                event(row, "FLAGGED", flag.label(), flaggedAt);
            }
            return row;
        });
    }

    List<Flag> flags(Exam exam, OnlineSitting sitting, Instant endedAt, String reason) {
        List<Instant> times = snapshots.takenTimes(sitting.getId());
        FlagRules.Sitting facts = new FlagRules.Sitting(
                sitting.getStartedAt(),
                endedAt,
                times,
                sitting.getTabSwitches(),
                sitting.getOtherDevices(),
                reason.equals("WARNINGS"),
                sitting.getWarnings());
        FlagRules.Rules rules = new FlagRules.Rules(exam.getSnapshotGapMinutes(), exam.getAllowedTabSwitches());
        return FlagRules.flags(facts, rules);
    }

    static String submitLabel(String reason) {
        if (reason.equals("TIME_UP")) {
            return "Submitted when time ran out";
        }
        if (reason.equals("WARNINGS")) {
            return "Submitted for review after the last warning";
        }
        return "Submitted by the student";
    }

    // ------------------------------------------------------------------ views

    MyExam myExam(Exam exam, OnlineSitting sitting, Instant now) {
        String step = step(exam, sitting, now);
        CourseView course = new CourseView(exam.getCourseId(), exam.getCourseCode(), exam.getCourseTitle());
        MySitting mine = sitting == null ? null : mySitting(exam, sitting, now);
        return new MyExam(
                exam.getId(),
                course,
                exam.getTitle(),
                exam.getOpensAt(),
                exam.getClosesAt(),
                Labels.window(exam.getOpensAt(), exam.getClosesAt()),
                exam.getDurationMinutes(),
                exam.getSnapshotIntervalSeconds(),
                exam.getMaxWarnings(),
                step,
                stepLabel(step, exam),
                mine);
    }

    /** What she must do next: CHECK, CONSENT, WAIT (not open yet), START, CONTINUE, CLOSED (missed) or DONE. */
    static String step(Exam exam, OnlineSitting sitting, Instant now) {
        if (sitting != null && sitting.getStatus() == OnlineSitting.Status.SUBMITTED) {
            return "DONE";
        }
        if (sitting != null && sitting.getStatus() == OnlineSitting.Status.IN_PROGRESS) {
            return "CONTINUE";
        }
        if (exam.getClosesAt() != null && !now.isBefore(exam.getClosesAt())) {
            return "CLOSED";
        }
        if (sitting == null || !sitting.isCameraOk() || !sitting.isBrowserOk()) {
            return "CHECK";
        }
        if (sitting.getConsentAt() == null) {
            return "CONSENT";
        }
        if (exam.getOpensAt() != null && now.isBefore(exam.getOpensAt())) {
            return "WAIT";
        }
        return "START";
    }

    static String stepLabel(String step, Exam exam) {
        switch (step) {
            case "CHECK":
                return "Check your camera and browser";
            case "CONSENT":
                return "Read and agree to the camera rules";
            case "WAIT":
                return "Opens " + Labels.at(exam.getOpensAt());
            case "START":
                return "Start the exam";
            case "CONTINUE":
                return "Continue the exam";
            case "CLOSED":
                return "This exam closed " + Labels.at(exam.getClosesAt());
            default:
                return "Submitted";
        }
    }

    MySitting mySitting(Exam exam, OnlineSitting sitting, Instant now) {
        boolean checked = sitting.isCameraOk() && sitting.isBrowserOk();
        int left = Math.max(0, exam.getMaxWarnings() - sitting.getWarnings());
        String receipt = sitting.getSubmittedAt() == null ? null : receipt(exam, sitting);
        return new MySitting(
                sitting.getId(),
                sitting.getStatus().name(),
                checked,
                sitting.getConsentAt() != null,
                sitting.getStartedAt(),
                sitting.getEndsAt(),
                secondsLeft(sitting, now),
                sitting.getWarnings(),
                left,
                sitting.getSubmittedAt(),
                receipt,
                result(sitting),
                resultLabel(sitting),
                resultNote(sitting));
    }

    /** PX-07: what the student sees of the review. */
    static String result(OnlineSitting sitting) {
        if (sitting.getStatus() != OnlineSitting.Status.SUBMITTED) {
            return null;
        }
        if (sitting.getOutcome() != null) {
            return "PANEL_" + sitting.getOutcome().name();
        }
        return sitting.getReview().name();
    }

    static String resultLabel(OnlineSitting sitting) {
        String result = result(sitting);
        if (result == null) {
            return null;
        }
        switch (result) {
            case "PENDING":
                return "Submitted · being reviewed by the exam officer";
            case "CLEARED":
                return "Reviewed · released for marking";
            case "REFERRED":
                return "Referred to the exam misconduct panel · your result is held until it decides";
            case "PANEL_CLEARED":
                return "The panel cleared you · released for marking";
            case "PANEL_MARK_ZERO":
                return "The panel recorded a zero for this exam";
            default:
                return "Submitted";
        }
    }

    /** The reason she is shown: the exam officer's note once decided (a summary; the full case stays with the panel). */
    static String resultNote(OnlineSitting sitting) {
        if (sitting.getOutcome() != null) {
            return sitting.getOutcomeNote();
        }
        if (sitting.getReview() == OnlineSitting.Review.CLEARED || sitting.getReview() == OnlineSitting.Review.REFERRED) {
            return sitting.getReviewNote();
        }
        return null;
    }

    /** "MTH-ONL-0153": the course prefix and the last four digits of her matric number. */
    static String receipt(Exam exam, OnlineSitting sitting) {
        String prefix = exam.getCourseCode() == null ? "EXAM" : exam.getCourseCode().split(" ")[0];
        String digits = sitting.getMatricNumber().replaceAll("[^0-9]", "");
        String last = digits.length() <= 4 ? digits : digits.substring(digits.length() - 4);
        return prefix + "-ONL-" + last;
    }

    // ------------------------------------------------------------------ helpers

    private StudentRef me(CurrentUser cu) {
        if (cu.activeRole() != Role.STUDENT) {
            throw ApiException.forbidden();
        }
        StudentRef student;
        try {
            student = peers.studentByUser(cu.userId());
        } catch (ApiException e) {
            student = null;
        }
        if (student == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "not_a_student", "We could not find your student record. Contact the ODeL office.");
        }
        return student;
    }

    /** An online exam that is published; drafts and centre exams are not found. */
    private Exam onlineExam(UUID examId) {
        Exam exam = exams.findInTenant(examId).orElse(null);
        if (exam == null || !exam.isOnlineProctored() || exam.getStatus() == Exam.Status.DRAFT) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that online exam.");
        }
        return exam;
    }

    private CourseStudent onClassList(Exam exam, StudentRef student) {
        for (CourseStudent listed : directory.classList(exam.getCourseId(), exam.getSemesterId())) {
            if (listed.studentId().equals(student.id())) {
                return listed;
            }
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "not_registered", "You are not registered for " + exam.getCourseCode()
                + " this semester, so you cannot sit its exam.");
    }

    private OnlineSitting sittingFor(Exam exam, StudentRef student, CourseStudent listed, Instant now) {
        OnlineSitting existing = sittings.find(exam.getId(), student.id()).orElse(null);
        if (existing != null) {
            return existing;
        }
        OnlineSitting created = new OnlineSitting();
        created.setId(UUID.randomUUID());
        created.setExamId(exam.getId());
        created.setStudentId(student.id());
        created.setUserId(student.userId());
        created.setMatricNumber(student.matricNumber());
        created.setFullName(student.fullName());
        created.setCentreName(listed.centreName());
        created.setStatus(OnlineSitting.Status.CHECKING);
        created.setReview(OnlineSitting.Review.NONE);
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        return created;
    }

    private OnlineSitting mySitting(CurrentUser cu, UUID sittingId) {
        if (cu.activeRole() != Role.STUDENT) {
            throw ApiException.forbidden();
        }
        OnlineSitting sitting = sittings.findInTenant(sittingId).orElse(null);
        if (sitting == null || !sitting.getUserId().equals(cu.userId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam sitting.");
        }
        return sitting;
    }

    private OnlineSitting mySittingInProgress(CurrentUser cu, UUID sittingId) {
        OnlineSitting sitting = mySitting(cu, sittingId);
        if (sitting.getStatus() == OnlineSitting.Status.SUBMITTED) {
            throw new ApiException(HttpStatus.CONFLICT, "already_submitted", "This exam is already submitted.");
        }
        if (sitting.getStatus() != OnlineSitting.Status.IN_PROGRESS) {
            throw new ApiException(HttpStatus.CONFLICT, "not_started", "You have not started this exam.");
        }
        return sitting;
    }

    static void requireChecked(OnlineSitting sitting) {
        if (sitting == null || !sitting.isCameraOk() || !sitting.isBrowserOk()) {
            throw new ApiException(HttpStatus.CONFLICT, "check_first", "Check your camera and browser first.");
        }
    }

    static void requireNotSubmitted(OnlineSitting sitting, Exam exam) {
        if (sitting != null && sitting.getStatus() == OnlineSitting.Status.SUBMITTED) {
            throw new ApiException(HttpStatus.CONFLICT, "already_submitted", "You have already submitted the " + exam.getCourseCode() + " exam.");
        }
    }

    static void requireOpen(Exam exam, Instant now) {
        if (exam.getOpensAt() != null && now.isBefore(exam.getOpensAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "not_open", "The " + exam.getCourseCode() + " exam opens " + Labels.at(exam.getOpensAt()) + ".");
        }
        if (exam.getClosesAt() != null && !now.isBefore(exam.getClosesAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "closed", "The " + exam.getCourseCode() + " exam closed " + Labels.at(exam.getClosesAt())
                    + ". Contact the ODeL office.");
        }
    }

    /** The exam's length from now, but never past the window's close. */
    static Instant endsAt(Exam exam, Instant now) {
        Instant byDuration = now.plus(Duration.ofMinutes(exam.getDurationMinutes()));
        if (exam.getClosesAt() != null && exam.getClosesAt().isBefore(byDuration)) {
            return exam.getClosesAt();
        }
        return byDuration;
    }

    static boolean timeIsUp(OnlineSitting sitting, Instant now) {
        return sitting.getEndsAt() != null && now.isAfter(sitting.getEndsAt().plus(GRACE));
    }

    static long secondsLeft(OnlineSitting sitting, Instant now) {
        if (sitting.getEndsAt() == null || sitting.getStatus() != OnlineSitting.Status.IN_PROGRESS) {
            return 0;
        }
        return Math.max(0, Duration.between(now, sitting.getEndsAt()).getSeconds());
    }

    /** When the photo was taken, as the browser says, kept between the start and now. */
    static Instant takenAt(Instant said, Instant startedAt, Instant now) {
        if (said == null || said.isAfter(now)) {
            return now;
        }
        if (startedAt != null && said.isBefore(startedAt)) {
            return startedAt;
        }
        return said;
    }

    private static ApiException timeUp() {
        return new ApiException(HttpStatus.CONFLICT, "time_up", "Time is up. Your exam was submitted with the answers you had saved.");
    }

    private static ApiException tooLarge(Exam exam) {
        return new ApiException(HttpStatus.BAD_REQUEST, "too_large", "A camera photo can be at most " + exam.getSnapshotMaxKb()
                + " KB. Reload the exam page: the photos it takes are smaller.");
    }

    private String snapshotPrefix(OnlineSitting sitting) {
        return "exam/" + TenantContext.require() + "/proctoring/" + sitting.getExamId() + "/" + sitting.getId();
    }

    private void event(OnlineSitting sitting, String kind, String detail, Instant at) {
        ProctorEvent event = new ProctorEvent();
        event.setId(UUID.randomUUID());
        event.setSittingId(sitting.getId());
        event.setKind(kind);
        event.setDetail(detail);
        event.setAt(at);
        events.save(event);
    }

    private void lock(UUID sittingId) {
        jdbc.queryForObject("select pg_advisory_xact_lock(?)", Object.class, sittingId.getMostSignificantBits() ^ sittingId.getLeastSignificantBits());
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() > max) {
            return trimmed.substring(0, max);
        }
        return trimmed;
    }
}
