package com.odel.content.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.content.client.VideoGateway;
import com.odel.content.client.VideoHostException;
import com.odel.content.dto.ContentDtos.RecordingIn;
import com.odel.content.dto.ContentDtos.RecordingView;
import com.odel.content.dto.PeerDtos.SemesterItem;
import com.odel.content.dto.PeerDtos.TaughtCourse;
import com.odel.content.entity.Item;
import com.odel.content.entity.Offering;
import com.odel.content.entity.Week;
import com.odel.content.repository.ItemRepository;
import com.odel.content.repository.OfferingRepository;
import com.odel.content.repository.WeekRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Class recordings from live-service (B4): a VIDEO item in the week the class belongs to, whose bytes live-service streams from the
 * lecturer's Google Drive through here straight into the video host (nothing on disk, nothing through a browser). From then on it is an
 * ordinary video: Bunny's webhook and the re-check make it ready.
 */
@Service
public class RecordingService {
    private final Directory directory;
    private final OfferingRepository offerings;
    private final WeekRepository weeks;
    private final ItemRepository items;
    private final VideoGateway videos;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RecordingService(Directory directory, OfferingRepository offerings, WeekRepository weeks, ItemRepository items, VideoGateway videos,
                            AuditService audit, TransactionTemplate tx, Clock clock) {
        this.directory = directory;
        this.offerings = offerings;
        this.weeks = weeks;
        this.items = items;
        this.videos = videos;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** The week a class on that date belongs to: the latest week opening on or before it, else week 1. */
    static Week weekFor(List<Week> list, LocalDate date) {
        Week best = null;
        for (Week w : list) {
            if (w.getOpensOn() != null && !w.getOpensOn().isAfter(date) && (best == null || w.getOpensOn().isAfter(best.getOpensOn())
                    || (w.getOpensOn().equals(best.getOpensOn()) && w.getNumber() > best.getNumber()))) best = w;
        }
        if (best != null) return best;
        return list.stream().min(Comparator.comparingInt(Week::getNumber)).orElse(null);
    }

    public RecordingView create(RecordingIn in) {
        if (in == null || in.courseId() == null || in.semesterId() == null || in.sourceRef() == null || in.title() == null) {
            throw ApiException.badRequest("invalid", "courseId, semesterId, sourceRef and title are needed.");
        }
        return tx.execute(s -> {
            Item found = items.bySource(in.sourceRef()).orElse(null);
            if (found != null) return view(found);
            SemesterItem sem = directory.semester(in.semesterId());
            TaughtCourse t = directory.taught(sem.sessionId(), in.courseId());
            if (t == null) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "That course is not in the catalogue this session.");
            Offering o = directory.ensure(t.course(), sem);
            LocalDate date = in.classDate() == null ? directory.today() : in.classDate();
            Week w = weekFor(weeks.forOffering(o.getId()), date);
            Instant now = clock.instant();
            if (w == null) {
                w = new Week();
                w.setId(UUID.randomUUID());
                w.setOfferingId(o.getId());
                w.setNumber(1);
                w.setTitle("Live class recordings");
                w.setOpensOn(date);
                w.setCreatedAt(now);
                w.setUpdatedAt(now);
                weeks.save(w);
            }
            String title = in.title().length() > 200 ? in.title().substring(0, 200) : in.title();
            Item i = new Item();
            i.setId(UUID.randomUUID());
            i.setOfferingId(o.getId());
            i.setWeekId(w.getId());
            i.setPosition(items.lastPosition(w.getId()) + 1);
            i.setKind(Item.Kind.VIDEO);
            i.setTitle(title);
            i.setStatus(Item.Status.UPLOADING);
            i.setFileName("recording.mp4");
            i.setContentType("video/mp4");
            i.setOriginalSizeBytes(in.sizeBytes());
            i.setCreatedBy(in.createdBy());
            i.setCreatedByName(in.createdByName() == null ? "Live class" : in.createdByName());
            i.setCreatedAt(now);
            i.setUpdatedAt(now);
            i.setSourceRef(in.sourceRef());
            try {
                i.setVideoId(videos.createVideo(title));
            } catch (VideoHostException e) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "video_host_down", "The video host is not answering. Try again in a few minutes.");
            }
            items.save(i);
            audit.record(new AuditService.Entry(TenantContext.require(), new AuditService.Actor(in.createdBy(), TenantContext.require(),
                    i.getCreatedByName(), null), "CONTENT_ITEM_ADDED", "CONTENT", i.getId(),
                    o.getCourseCode() + " week " + w.getNumber() + ": class recording \"" + title + "\" added from the live class", null, null));
            return view(i);
        });
    }

    /** Streams the bytes into the video host. The item must still be waiting for its file. */
    public RecordingView upload(UUID itemId, InputStream in, long length) {
        Item i = tx.execute(s -> item(itemId));
        if (i.getStatus() != Item.Status.UPLOADING && i.getStatus() != Item.Status.FAILED) return view(i);
        String videoId = i.getVideoId();
        if (i.getStatus() == Item.Status.FAILED || videoId == null) {
            videoId = tx.execute(s -> {
                Item x = item(itemId);
                x.setVideoId(videos.createVideo(x.getTitle()));
                x.setStatus(Item.Status.UPLOADING);
                x.setFailureCode(null);
                x.setFailureMessage(null);
                return x.getVideoId();
            });
        }
        long sent;
        try {
            sent = videos.upload(videoId, in, length);
        } catch (VideoHostException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "upload_failed", "The recording could not be sent to the video host: " + e.getMessage());
        }
        return tx.execute(s -> {
            Item x = item(itemId);
            Instant now = clock.instant();
            if (x.getStatus() == Item.Status.UPLOADING) x.setStatus(Item.Status.PROCESSING);
            x.setUploadedAt(now);
            x.setUpdatedAt(now);
            x.setOriginalSizeBytes(sent);
            return view(x);
        });
    }

    public RecordingView get(UUID itemId) {
        return tx.execute(s -> view(item(itemId)));
    }

    public RecordingView hidden(UUID itemId, boolean hidden) {
        return tx.execute(s -> {
            Item i = item(itemId);
            i.setHidden(hidden);
            i.setUpdatedAt(clock.instant());
            return view(i);
        });
    }

    Item item(UUID id) {
        Item i = items.findInTenant(id).orElseThrow(ApiException::notFound);
        if (i.getReplacesItemId() != null) throw ApiException.notFound();
        return i;
    }

    RecordingView view(Item i) {
        Offering o = offerings.findInTenant(i.getOfferingId()).orElseThrow(ApiException::notFound);
        Week w = weeks.findInTenant(i.getWeekId()).orElse(null);
        Long size = i.qualityMap().getOrDefault("360p", i.getOriginalSizeBytes());
        return new RecordingView(i.getId(), o.getId(), w == null ? null : w.getId(), w == null ? null : w.getNumber(), i.getKind().name(),
                o.getCourseId(), o.getSemesterId(), i.getStatus().name(), i.isHidden(), i.getDurationSeconds(), size, i.getVideoId(), i.getTitle());
    }
}
