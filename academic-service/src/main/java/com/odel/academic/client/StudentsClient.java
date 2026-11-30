package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.Roster;
import com.odel.academic.dto.CloseDtos.StudentRef;
import com.odel.academic.dto.PeerDtos.StudentsSummary;
import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** The students service: its numbers (the other half of B1; zero until it answers), the roster and promotions (B11). */
@Component
public class StudentsClient {
    private final InternalClient internal;

    public StudentsClient(InternalClient internal) {
        this.internal = internal;
    }

    public record PromotionItem(UUID studentId, int level, String status) {}

    public record PromotionIn(List<PromotionItem> items, String reason, UUID actorUserId, String actorName) {}

    public record PromotionDone(int changed) {}

    /** Every student of the university (B11: who to tell, who to promote). Throws when student-service does not answer. */
    public List<StudentRef> roster() {
        Roster roster = internal.get(InternalClient.Service.STUDENTS, "/internal/students/roster", Roster.class);
        if (roster == null || roster.items() == null) {
            return List.of();
        }
        return roster.items();
    }

    /** The signed-in student's record; 404 when there is none. */
    public StudentRef byUser(UUID userId) {
        return internal.get(InternalClient.Service.STUDENTS, "/internal/students/by-user/" + userId, StudentRef.class);
    }

    /** Sets levels and statuses in one batch (a promotion, or its undo). */
    public PromotionDone applyPromotions(PromotionIn in) {
        return internal.post(InternalClient.Service.STUDENTS, "/internal/students/promotions", in, PromotionDone.class);
    }

    public StudentsSummary summary() {
        try {
            StudentsSummary s = internal.get(InternalClient.Service.STUDENTS, "/internal/students/summary", StudentsSummary.class);
            return s == null ? StudentsSummary.NONE : s;
        } catch (ApiException e) {
            return StudentsSummary.NONE;
        }
    }
}
