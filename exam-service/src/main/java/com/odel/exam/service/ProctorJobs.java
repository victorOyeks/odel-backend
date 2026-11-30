package com.odel.exam.service;

import com.odel.common.files.StorageService;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.config.ExamProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Every minute: online sittings whose time ran out (and the 30 seconds' grace) are submitted with the answers saved, in batches of 200;
 * webcam photos past their keep period are deleted from storage, in batches of 500.
 */
@Service
public class ProctorJobs {
    private static final Logger log = LoggerFactory.getLogger(ProctorJobs.class);

    record Due(UUID tenantId, UUID sittingId) {}

    record OldPhoto(UUID id, String fileKey) {}

    private final JdbcTemplate jdbc;
    private final OnlineExamService online;
    private final StorageService storage;
    private final ExamProperties props;
    private final Clock clock;

    public ProctorJobs(JdbcTemplate jdbc, OnlineExamService online, StorageService storage, ExamProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.online = online;
        this.storage = storage;
        this.props = props;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void tick() {
        if (!props.jobsEnabled()) {
            return;
        }
        try {
            submitTimedOut();
            deleteOldPhotos();
        } catch (RuntimeException e) {
            log.warn("Proctoring jobs failed: {}", e.getMessage(), e);
        }
    }

    /** Submits every sitting still running after its end and the grace; returns how many. */
    public int submitTimedOut() {
        Instant due = clock.instant().minus(OnlineExamService.GRACE);
        List<Due> list = jdbc.query("""
                select tenant_id, id from online_sittings where status = 'IN_PROGRESS' and ends_at < ? order by ends_at limit 200""",
                (row, index) -> new Due(row.getObject(1, UUID.class), row.getObject(2, UUID.class)),
                Timestamp.from(due));
        int done = 0;
        for (Due sitting : list) {
            try {
                TenantContext.runAs(sitting.tenantId(), () -> online.finish(sitting.sittingId(), "TIME_UP"));
                done++;
            } catch (RuntimeException e) {
                log.warn("Online sitting {} not submitted: {}", sitting.sittingId(), e.getMessage());
            }
        }
        return done;
    }

    /** Deletes photos whose keep period is over (the record stays, marked deleted, so the timeline still shows a photo was taken). */
    public int deleteOldPhotos() {
        Instant now = clock.instant();
        List<OldPhoto> list = jdbc.query("""
                select id, file_key from proctor_snapshots where deleted_at is null and delete_after < ? order by delete_after limit 500""",
                (row, index) -> new OldPhoto(row.getObject(1, UUID.class), row.getString(2)),
                Timestamp.from(now));
        List<UUID> deleted = new ArrayList<>();
        for (OldPhoto photo : list) {
            if (storage.delete(photo.fileKey())) {
                deleted.add(photo.id());
            }
        }
        if (!deleted.isEmpty()) {
            List<Object[]> rows = new ArrayList<>();
            for (UUID id : deleted) {
                rows.add(new Object[]{Timestamp.from(now), id});
            }
            jdbc.batchUpdate("update proctor_snapshots set deleted_at = ? where id = ?", rows);
        }
        return deleted.size();
    }
}
