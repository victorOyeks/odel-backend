package com.odel.cbt.controller.internal;

import com.odel.cbt.entity.Attempt;
import com.odel.cbt.entity.Candidate;
import com.odel.cbt.entity.ExamSlot;
import com.odel.cbt.repository.AttemptRepository;
import com.odel.cbt.repository.CandidateRepository;
import com.odel.cbt.repository.SlotRepository;
import com.odel.common.tenancy.TenantContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

/** For exam-service (marking progress) and B6 results: attempts and who sat or was absent, per exam. Internal key only. */
@RestController
@RequestMapping("/internal/cbt")
public class CbtInternalController {
    private final SlotRepository slots;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final com.odel.cbt.service.RoomComputers computers;

    public CbtInternalController(SlotRepository slots, CandidateRepository candidates, AttemptRepository attempts,
                                 com.odel.cbt.service.RoomComputers computers) {
        this.slots = slots;
        this.candidates = candidates;
        this.attempts = attempts;
        this.computers = computers;
    }

    /** reporting-service (B7 · DR-06): a centre's computers, working and out of service. Read-only. */
    @GetMapping("/centres/{centreId}/computers")
    public Map<String, Object> centreComputers(@PathVariable UUID centreId) {
        TenantContext.require();
        return computers.centreComputers(centreId);
    }

    /** centre-service (B7 · CD-01, CD-07): a centre's rooms with their out-of-order seats, working computers and the last check. */
    @GetMapping("/centres/{centreId}/rooms")
    public Map<String, Object> centreRooms(@PathVariable UUID centreId) {
        TenantContext.require();
        return computers.centreRooms(centreId);
    }

    /**
     * academic-service (B11, before a semester closes): exams whose answers are not all with exam-service yet (still writing, a hall
     * holding unsynced answers, or not yet handed over) → {"items":[{"examId","attempts"}]}.
     */
    @GetMapping("/unsynced")
    @Transactional(readOnly = true)
    public Map<String, Object> unsynced() {
        TenantContext.require();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object[] row : attempts.notHandedOverByExam()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("examId", row[0]);
            item.put("attempts", row[1]);
            items.add(item);
        }
        return Map.of("items", items);
    }

    @GetMapping("/attempts")
    @Transactional(readOnly = true)
    public Map<String, Object> attempts(@RequestParam UUID examId) {
        TenantContext.require();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Attempt a : attempts.forExam(examId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("attemptId", a.getId());
            m.put("studentId", a.getStudentId());
            m.put("status", a.getStatus().name());
            m.put("submittedAt", a.getSubmittedAt());
            m.put("submitKind", a.getSubmitKind() == null ? null : a.getSubmitKind().name());
            m.put("handedOver", a.getHandoverStatus() == Attempt.Handover.DONE);
            out.add(m);
        }
        return Map.of("items", out);
    }

    @GetMapping("/candidates")
    @Transactional(readOnly = true)
    public Map<String, Object> candidates(@RequestParam UUID examId) {
        TenantContext.require();
        List<ExamSlot> ss = slots.forExam(examId).stream().filter(ExamSlot::live).toList();
        if (ss.isEmpty()) return Map.of("items", List.of());
        List<Candidate> cs = candidates.forSlots(ss.stream().map(ExamSlot::getId).toList());
        Map<UUID, Attempt> att = attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream().collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Candidate c : cs) {
            if (c.getStatus() != Candidate.Status.BOOKED) continue;
            Attempt a = att.get(c.getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", c.getStudentId());
            m.put("slotId", c.getSlotId());
            m.put("centreId", c.getCentreId());
            m.put("state", a != null ? (a.submitted() ? "SUBMITTED" : a.getStatus().name()) : c.getAttendance() == Candidate.Attendance.ABSENT ? "ABSENT"
                    : c.getAttendance() == Candidate.Attendance.PRESENT ? "PRESENT" : c.eligible() ? "BOOKED" : "NOT_ELIGIBLE");
            m.put("absenceReason", c.getAbsenceReason());
            m.put("makeupCandidateId", c.getMovedToCandidateId());
            out.add(m);
        }
        return Map.of("items", out);
    }
}
