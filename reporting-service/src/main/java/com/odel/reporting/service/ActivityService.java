package com.odel.reporting.service;

import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.entity.Snapshot.Centre;
import com.odel.reporting.entity.StudentRow;
import com.odel.reporting.repository.StoreRepository;
import com.odel.reporting.repository.StoreRepository.StudentQuery;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The interface centre-service reads (docs/api-b7-reporting.md section 7): activity per student, a centre's activity summary. From the store. */
@Service
public class ActivityService {
    private final StoreRepository store;

    public ActivityService(StoreRepository store) {
        this.store = store;
    }

    Instant computedAt() {
        return store.university().map(StoreRepository.Stored::computedAt).orElse(null);
    }

    public ActivityList students(UUID centreId, Collection<UUID> ids) {
        if (centreId == null && (ids == null || ids.isEmpty())) return new ActivityList(List.of(), computedAt());
        List<StudentRow> rows = store.allStudents(new StudentQuery(centreId == null ? null : List.of(centreId), null, null, null, null, null, null, null,
                ids == null || ids.isEmpty() ? null : ids, null, 0, 0));
        return new ActivityList(rows.stream().map(r -> new ActivityItem(r.studentId(), r.lastActiveAt(), r.inactive(), r.daysInactive(), r.attendancePercent())).toList(),
                computedAt());
    }

    public CentreActivity centre(UUID centreId) {
        Centre c = store.centre(centreId).orElse(null);
        if (c == null) return new CentreActivity(0, 0, null, computedAt());
        return new CentreActivity(c.students(), c.inactive(), c.weeklyActivePercent(), computedAt());
    }
}
