package com.odel.student.service;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.student.dto.PromotionDtos.PromotionDone;
import com.odel.student.dto.PromotionDtos.PromotionIn;
import com.odel.student.dto.PromotionDtos.PromotionItem;
import com.odel.student.entity.Student;
import com.odel.student.repository.StudentBulkRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Levels and statuses set by academic-service when the next session starts (B11): promoted, kept at their level, or GRADUATED; the
 * same call puts them back when a promotion is undone. One batch update, status changes kept in the student's history.
 */
@Service
public class PromotionService {
    private final JdbcTemplate jdbc;
    private final StudentBulkRepository bulk;
    private final Clock clock;

    public PromotionService(JdbcTemplate jdbc, StudentBulkRepository bulk, Clock clock) {
        this.jdbc = jdbc;
        this.bulk = bulk;
        this.clock = clock;
    }

    /** Sets each listed student's level and status; students of another university are skipped. */
    @Transactional
    public PromotionDone apply(PromotionIn in) {
        UUID tenantId = TenantContext.require();
        List<PromotionItem> items = in.items() == null ? List.of() : in.items();
        if (items.isEmpty()) {
            return new PromotionDone(0);
        }
        checkStatuses(items);
        Map<UUID, String> statusBefore = currentStatuses(tenantId, items);
        Instant now = clock.instant();
        List<Object[]> updates = new ArrayList<>();
        List<StudentBulkRepository.StatusChange> changes = new ArrayList<>();
        for (PromotionItem item : items) {
            String before = statusBefore.get(item.studentId());
            if (before == null) {
                continue;
            }
            updates.add(new Object[]{item.level(), item.status(), Timestamp.from(now), tenantId, item.studentId()});
            if (!before.equals(item.status())) {
                changes.add(new StudentBulkRepository.StatusChange(item.studentId(), before, item.status(), in.reason()));
            }
        }
        jdbc.batchUpdate("update students set level = ?, status = ?, updated_at = ? where tenant_id = ? and id = ?", updates);
        if (!changes.isEmpty()) {
            bulk.history(tenantId, changes, in.actorUserId(), in.actorName(), now);
        }
        return new PromotionDone(updates.size());
    }

    private static void checkStatuses(List<PromotionItem> items) {
        for (PromotionItem item : items) {
            try {
                Student.Status.valueOf(item.status());
            } catch (IllegalArgumentException | NullPointerException e) {
                throw ApiException.badRequest("invalid", "Unknown status " + item.status() + ".");
            }
        }
    }

    /** student id → status now, for the listed students of this university (one query). */
    private Map<UUID, String> currentStatuses(UUID tenantId, List<PromotionItem> items) {
        UUID[] ids = new UUID[items.size()];
        for (int index = 0; index < items.size(); index++) {
            ids[index] = items.get(index).studentId();
        }
        Map<UUID, String> out = new HashMap<>();
        jdbc.query("select id, status from students where tenant_id = ? and id = any(?)",
                row -> {
                    out.put(row.getObject("id", UUID.class), row.getString("status"));
                },
                tenantId, ids);
        return out;
    }
}
