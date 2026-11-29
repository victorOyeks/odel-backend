package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.live.client.ContentClient;
import com.odel.live.client.MeetingProvider;
import com.odel.live.client.MeetingProvider.ProviderException;
import com.odel.live.client.MeetingProvider.RecordingFile;
import com.odel.live.config.LiveClock;
import com.odel.live.dto.LiveDtos.AttachIn;
import com.odel.live.dto.LiveDtos.ClassView;
import com.odel.live.dto.PeerDtos.RecordingIn;
import com.odel.live.dto.PeerDtos.RecordingView;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.LiveClass.RecordingStatus;
import com.odel.live.entity.Series;
import com.odel.live.repository.ClassRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Recordings (FR-6.3, LC-05 … LC-05f): after a Meet class, Meet is asked every 30 minutes for 24 hours; the Drive file is streamed
 * server-side into content-service (and on into Bunny) as a video in the class's week; it is published when Bunny has prepared it, and
 * students are told. Staff can hide it, show it, say it was not recorded, try again, or attach a video they uploaded by hand.
 */
@Service
public class RecordingService {
    private static final Logger log = LoggerFactory.getLogger(RecordingService.class);
    static final Duration EVERY = Duration.ofMinutes(30), FOR = Duration.ofHours(24);
    static final int ATTEMPTS = 3;
    private final ScheduleService schedule;
    private final AccessService access;
    private final GoogleAccountService google;
    private final MeetingProvider provider;
    private final ContentClient content;
    private final ClassRepository classes;
    private final Notifier notifier;
    private final AuditService audit;
    private final LiveClock clock;
    private final TransactionTemplate tx;

    public RecordingService(ScheduleService schedule, AccessService access, GoogleAccountService google, MeetingProvider provider, ContentClient content,
                            ClassRepository classes, Notifier notifier, AuditService audit, LiveClock clock, TransactionTemplate tx) {
        this.schedule = schedule;
        this.access = access;
        this.google = google;
        this.provider = provider;
        this.content = content;
        this.classes = classes;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
    }

    void update(UUID classId, Consumer<LiveClass> change) {
        tx.executeWithoutResult(s -> classes.findInTenant(classId).ifPresent(c -> {
            change.accept(c);
            c.setUpdatedAt(clock.now());
        }));
    }

    void log(CurrentUser cu, String action, UUID id, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), cu == null ? AuditService.Actor.SYSTEM : access.actor(cu), action, "LIVE", id, summary, null, null));
    }

    // ------------------------------------------------------------------ the job, one class at a time (in its university)

    /** Moves one ended class's recording on. True when its state changed. */
    public boolean step(UUID classId) {
        LiveClass c = tx.execute(s -> classes.findInTenant(classId).orElse(null));
        if (c == null || c.cancelled()) return false;
        Instant now = clock.now();
        if (!c.ended(now)) return false;
        Series s = tx.execute(st -> schedule.seriesOf(c));
        switch (c.getRecordingStatus()) {
            case NONE -> {
                boolean meet = s.getMode() == Series.Mode.GOOGLE_MEET && s.getMeetingCode() != null;
                update(classId, x -> x.setRecordingStatus(meet ? RecordingStatus.WAITING : RecordingStatus.MANUAL));
                if (meet) look(c, s, now);
                return true;
            }
            case WAITING -> {
                if (c.getRecordingCheckedAt() != null && now.isBefore(c.getRecordingCheckedAt().plus(EVERY))) return false;
                return look(c, s, now);
            }
            case COPYING -> {
                // a copy that did not finish (a restart): try again after 2 hours
                if (c.getRecordingCheckedAt() != null && now.isBefore(c.getRecordingCheckedAt().plus(Duration.ofHours(2)))) return false;
                return copy(c, s, new RecordingFile(c.getRecordingFileId(), null, c.getRecordingSizeBytes(), "video/mp4"));
            }
            case PREPARING -> {
                return prepared(c);
            }
            default -> {
                return false;
            }
        }
    }

    /** One look at Meet: copy the file when it is there, else count the check; after 24 hours, not found. */
    boolean look(LiveClass c, Series s, Instant now) {
        RecordingFile f = null;
        String error = null;
        try {
            f = provider.recording(google.accessToken(s.getHostUserId()), s.getMeetingCode(), c.getStartsAt().minus(Duration.ofMinutes(30)), c.getEndsAt());
        } catch (ApiException | ProviderException e) {
            error = e.getMessage();
            log.info("Recording for {} not checked: {}", c.getId(), e.getMessage());
        }
        if (f != null) {
            RecordingFile file = f;
            update(c.getId(), x -> {
                x.setRecordingStatus(RecordingStatus.COPYING);
                x.setRecordingFileId(file.fileId());
                x.setRecordingSizeBytes(file.size());
                x.setRecordingCheckedAt(now);
            });
            return copy(classes.findInTenant(c.getId()).orElse(c), s, f);
        }
        int checks = c.getRecordingChecks() + 1;
        boolean over = checks >= Views.RECORDING_CHECKS || !now.isBefore(c.getEndsAt().plus(FOR));
        String why = error;
        update(c.getId(), x -> {
            x.setRecordingChecks(checks);
            x.setRecordingCheckedAt(now);
            if (over) {
                x.setRecordingStatus(RecordingStatus.NOT_FOUND);
                x.setRecordingError(why == null ? null : why.substring(0, Math.min(300, why.length())));
            }
        });
        if (over) {
            notifier.toLecturer(s.getHostUserId(), "live.recording_missing", Map.of("courseCode", c.getCourseCode(), "title", c.getTitle(),
                    "when", Labels.when(c.getStartsAt(), c.getEndsAt())), Notifier.staffLink(c.getId()));
            return true;
        }
        return false;
    }

    /** Drive → content-service → Bunny, streamed; then the item is being prepared. */
    boolean copy(LiveClass c, Series s, RecordingFile f) {
        Instant now = clock.now();
        try {
            RecordingView item = c.getRecordingItemId() != null ? content.get(c.getRecordingItemId())
                    : content.create(new RecordingIn(c.getCourseId(), c.getSemesterId(), Labels.date(c.getStartsAt()), c.getTitle() + " · class recording",
                    "live:" + c.getId(), s.getHostUserId(), s.getHostName(), f.size()));
            update(c.getId(), x -> {
                x.setRecordingItemId(item.itemId());
                x.setRecordingOfferingId(item.offeringId());
                x.setRecordingWeekNumber(item.weekNumber());
                x.setRecordingCheckedAt(now);
            });
            if ("UPLOADING".equals(item.status()) || "FAILED".equals(item.status())) {
                provider.download(google.accessToken(s.getHostUserId()), f, (in, length) -> content.upload(item.itemId(), in, length));
            }
            update(c.getId(), x -> {
                x.setRecordingStatus(RecordingStatus.PREPARING);
                x.setRecordingError(null);
            });
            return true;
        } catch (RuntimeException e) {
            log.warn("Recording of {} not copied: {}", c.getId(), e.getMessage());
            int attempts = c.getRecordingAttempts() + 1;
            update(c.getId(), x -> {
                x.setRecordingAttempts(attempts);
                x.setRecordingCheckedAt(now.minus(Duration.ofHours(2)).plus(EVERY));   // the next try in 30 minutes
                if (attempts >= ATTEMPTS) {
                    x.setRecordingStatus(RecordingStatus.FAILED);
                    x.setRecordingError("The recording could not be copied from Google Drive to the course page. Try again, or upload the file by hand.");
                }
            });
            if (attempts >= ATTEMPTS) notifier.toLecturer(s.getHostUserId(), "live.recording_missing", Map.of("courseCode", c.getCourseCode(), "title", c.getTitle(),
                    "when", Labels.when(c.getStartsAt(), c.getEndsAt())), Notifier.staffLink(c.getId()));
            return true;
        }
    }

    /** Asks content-service how the video is doing; published (and students told) once Bunny has prepared it. */
    boolean prepared(LiveClass c) {
        if (c.getRecordingItemId() == null) return false;
        RecordingView v;
        try {
            v = content.get(c.getRecordingItemId());
        } catch (RuntimeException e) {
            return false;
        }
        Instant now = clock.now();
        if ("READY".equals(v.status())) {
            update(c.getId(), x -> {
                x.setRecordingStatus(v.hidden() ? RecordingStatus.HIDDEN : RecordingStatus.PUBLISHED);
                x.setRecordingPublishedAt(now);
                x.setRecordingDurationSeconds(v.durationSeconds());
                x.setRecordingSizeBytes(v.sizeBytes());
                x.setRecordingWeekNumber(v.weekNumber());
                x.setRecordingOfferingId(v.offeringId());
            });
            log(null, "LIVE_RECORDING_PUBLISHED", c.getId(), c.getCourseCode() + ": recording of " + Labels.at(c.getStartsAt()) + " on week " + v.weekNumber());
            if (!v.hidden()) {
                LiveClass fresh = classes.findInTenant(c.getId()).orElse(c);
                notifier.toStudents(fresh, "live.recording_ready", Map.of("weekNumber", v.weekNumber() == null ? "" : v.weekNumber(),
                        "length", v.durationSeconds() == null ? "" : Labels.minutes(Math.max(1, v.durationSeconds() / 60)),
                        "size", v.sizeBytes() == null ? "" : Labels.size(v.sizeBytes())));
            }
            return true;
        }
        if ("FAILED".equals(v.status())) {
            update(c.getId(), x -> {
                x.setRecordingStatus(RecordingStatus.FAILED);
                x.setRecordingError("The video host could not prepare the recording. Try again, or upload the file by hand.");
            });
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ staff actions

    LiveClass editable(CurrentUser cu, UUID classId) {
        LiveClass c = schedule.liveClass(classId);
        access.edit(cu, schedule.courseOf(c));
        return c;
    }

    public ClassView hide(CurrentUser cu, UUID classId, boolean hide) {
        LiveClass c = editable(cu, classId);
        RecordingStatus from = c.getRecordingStatus();
        if (hide ? from != RecordingStatus.PUBLISHED : from != RecordingStatus.HIDDEN) {
            throw new ApiException(HttpStatus.CONFLICT, "no_recording", hide ? "There is no published recording to hide." : "The recording is not hidden.");
        }
        content.hidden(c.getRecordingItemId(), hide);
        String by = access.actor(cu).name();
        update(classId, x -> {
            x.setRecordingStatus(hide ? RecordingStatus.HIDDEN : RecordingStatus.PUBLISHED);
            x.setRecordingChangedByName(by);
            x.setRecordingChangedAt(clock.now());
        });
        log(cu, hide ? "LIVE_RECORDING_HIDDEN" : "LIVE_RECORDING_SHOWN", classId, c.getCourseCode() + ": recording of " + Labels.at(c.getStartsAt())
                + (hide ? " hidden from students" : " shown to students again"));
        return schedule.view(cu, schedule.liveClass(classId), hide ? "Hidden from students" : "Students can watch it again");
    }

    public ClassView notRecorded(CurrentUser cu, UUID classId) {
        LiveClass c = editable(cu, classId);
        if (!c.ended(clock.now())) throw new ApiException(HttpStatus.CONFLICT, "not_ended", "Wait until the class has ended.");
        if (c.getRecordingStatus() == RecordingStatus.PUBLISHED || c.getRecordingStatus() == RecordingStatus.HIDDEN
                || c.getRecordingStatus() == RecordingStatus.PREPARING || c.getRecordingStatus() == RecordingStatus.COPYING) {
            throw new ApiException(HttpStatus.CONFLICT, "has_recording", "This class has a recording. Hide it instead.");
        }
        String by = access.actor(cu).name();
        update(classId, x -> {
            x.setRecordingStatus(RecordingStatus.NOT_RECORDED);
            x.setRecordingChangedByName(by);
            x.setRecordingChangedAt(clock.now());
        });
        log(cu, "LIVE_RECORDING_NOT_RECORDED", classId, c.getCourseCode() + ": class of " + Labels.at(c.getStartsAt()) + " marked as not recorded");
        return schedule.view(cu, schedule.liveClass(classId), "Marked as not recorded");
    }

    public ClassView retry(CurrentUser cu, UUID classId) {
        LiveClass c = editable(cu, classId);
        Series s = schedule.seriesOf(c);
        if (s.getMode() != Series.Mode.GOOGLE_MEET) throw new ApiException(HttpStatus.CONFLICT, "not_meet",
                "This class used a pasted meeting link: upload the recording to the course week, then attach it.");
        RecordingStatus st = c.getRecordingStatus();
        if (st != RecordingStatus.FAILED && st != RecordingStatus.NOT_FOUND && st != RecordingStatus.NOT_RECORDED) {
            throw new ApiException(HttpStatus.CONFLICT, "nothing_to_retry", "The recording is " + Views.recordingLabel(c).toLowerCase(Locale.UK) + ".");
        }
        update(classId, x -> {
            x.setRecordingAttempts(0);
            x.setRecordingError(null);
            x.setRecordingCheckedAt(null);
            if (x.getRecordingFileId() != null) x.setRecordingStatus(RecordingStatus.COPYING);
            else {
                x.setRecordingStatus(RecordingStatus.WAITING);
                x.setRecordingChecks(Math.max(0, Views.RECORDING_CHECKS - 1));   // one more look now
            }
        });
        LiveClass fresh = schedule.liveClass(classId);
        if (fresh.getRecordingStatus() == RecordingStatus.COPYING) copy(fresh, s, new RecordingFile(fresh.getRecordingFileId(), null, fresh.getRecordingSizeBytes(), "video/mp4"));
        else look(fresh, s, clock.now());
        return schedule.view(cu, schedule.liveClass(classId), "Checked again: " + Views.recordingLabel(schedule.liveClass(classId)).toLowerCase(Locale.UK));
    }

    /** A video uploaded by hand to one of the course's weeks this semester becomes this class's recording. */
    public ClassView attach(CurrentUser cu, UUID classId, AttachIn in) {
        LiveClass c = editable(cu, classId);
        if (in == null || in.itemId() == null) throw ApiException.badRequest("invalid", "Choose the video to attach.");
        RecordingView v;
        try {
            v = content.get(in.itemId());
        } catch (ApiException e) {
            throw ApiException.badRequest("not_this_course", "That video is not in " + c.getCourseCode() + " this semester. Upload it to the course week first.");
        }
        if (!"VIDEO".equals(v.kind()) || !c.getCourseId().equals(v.courseId()) || !c.getSemesterId().equals(v.semesterId())) {
            throw ApiException.badRequest("not_this_course", "That video is not in " + c.getCourseCode() + " this semester. Upload it to the course week first.");
        }
        String by = access.actor(cu).name();
        update(classId, x -> {
            x.setRecordingItemId(v.itemId());
            x.setRecordingOfferingId(v.offeringId());
            x.setRecordingWeekNumber(v.weekNumber());
            x.setRecordingDurationSeconds(v.durationSeconds());
            x.setRecordingSizeBytes(v.sizeBytes());
            x.setRecordingError(null);
            x.setRecordingChangedByName(by);
            x.setRecordingChangedAt(clock.now());
            x.setRecordingStatus(RecordingStatus.PREPARING);
        });
        log(cu, "LIVE_RECORDING_ATTACHED", classId, c.getCourseCode() + ": \"" + v.title() + "\" (week " + v.weekNumber() + ") attached as the recording of " + Labels.at(c.getStartsAt()));
        prepared(schedule.liveClass(classId));
        return schedule.view(cu, schedule.liveClass(classId), "Recording attached");
    }
}
