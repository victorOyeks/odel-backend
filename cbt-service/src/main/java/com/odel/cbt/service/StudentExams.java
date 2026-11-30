package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** The student's exam timetable and slip (X-01, X-01b, X-01c, X-01d, X-03, E-22). Only published slots are shown. */
@Service
public class StudentExams {
    private final SlotRepository slots;
    private final SittingRepository sittings;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final Slips slips;
    private final SemesterDirectory calendar;
    private final CbtClock clock;

    public StudentExams(SlotRepository slots, SittingRepository sittings, CandidateRepository candidates, AttemptRepository attempts, Slips slips,
                        SemesterDirectory calendar, CbtClock clock) {
        this.slots = slots;
        this.sittings = sittings;
        this.candidates = candidates;
        this.attempts = attempts;
        this.slips = slips;
        this.calendar = calendar;
        this.clock = clock;
    }

    record Row(Candidate c, ExamSlot s, Sitting st, Attempt a) {}

    List<Row> rows(UUID studentId, UUID semesterId) {
        List<Candidate> cs = candidates.forStudent(studentId);
        if (cs.isEmpty()) return List.of();
        Map<UUID, ExamSlot> ss = slots.findAllInTenant(cs.stream().map(Candidate::getSlotId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(ExamSlot::getId, x -> x));
        Set<UUID> stIds = cs.stream().map(Candidate::getSittingId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, Sitting> sts = stIds.isEmpty() ? Map.of() : sittings.findAllById(stIds).stream().collect(Collectors.toMap(Sitting::getId, x -> x));
        Map<UUID, Attempt> att = attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream().collect(Collectors.toMap(Attempt::getCandidateId, x -> x));
        List<Row> out = new ArrayList<>();
        for (Candidate c : cs) {
            ExamSlot s = ss.get(c.getSlotId());
            if (s == null || s.getStatus() != ExamSlot.Status.PUBLISHED || !s.getSemesterId().equals(semesterId)) continue;
            if (c.getStatus() == Candidate.Status.WITHDRAWN) continue;
            Sitting st = c.getSittingId() == null ? null : sts.get(c.getSittingId());
            if (st != null && !st.getTenantId().equals(c.getTenantId())) st = null;
            out.add(new Row(c, s, st, att.get(c.getId())));
        }
        out.sort(Comparator.comparing((Row r) -> r.s().getStartsAt()));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> timetable(StudentRef me, UUID semesterId) {
        SemesterItem sem = calendar.require(semesterId);
        List<Row> rows = rows(me.id(), sem.id());
        Map<UUID, Row> byCandidate = rows.stream().collect(Collectors.toMap(r -> r.c().getId(), r -> r));
        Instant now = clock.now();
        boolean anyNotPaid = rows.stream().anyMatch(r -> r.c().booked() && r.c().getEligibility() == Candidate.Eligibility.NOT_PAID);
        List<Map<String, Object>> items = new ArrayList<>();
        boolean nextSet = false;
        for (Row r : rows) {
            Candidate c = r.c();
            ExamSlot s = r.s();
            String state;
            if (c.getStatus() == Candidate.Status.MOVED) state = "MOVED";
            else if (r.a() != null && r.a().getStatus() != Attempt.Status.IN_PROGRESS) state = "SUBMITTED";
            else if (r.a() != null) state = "WRITING";
            else if (c.getAttendance() == Candidate.Attendance.ABSENT) state = "ABSENT";
            else if (c.getAttendance() == Candidate.Attendance.PRESENT) state = "SAT";
            else if (!c.eligible()) state = "NOT_ELIGIBLE";
            else if (!c.seated() || c.getSlipIssuedAt() == null) state = "SEAT_TO_FOLLOW";
            else state = "SEATED";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("slotId", s.getId());
            m.put("candidateId", c.getId());
            m.put("course", Map.of("code", s.getCourseCode(), "title", s.getCourseTitle()));
            m.put("mode", s.getMode().name());
            m.put("kind", s.getKind().name());
            m.put("date", Labels.date(s.getStartsAt()).toString());
            m.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
            m.put("centre", c.getCentreName());
            boolean seatShown = c.seated() && c.getSlipIssuedAt() != null;
            m.put("room", seatShown && r.st() != null ? r.st().getRoomName() : null);
            m.put("seat", seatShown ? c.getSeat() : null);
            m.put("seatLabel", seatShown ? "Seat " + c.getSeat() : state.equals("NOT_ELIGIBLE") ? "No seat yet" : "Seat to follow");
            m.put("state", state);
            m.put("eligibilityLabel", c.eligible() ? null : Views.eligibilityLabel(c.getEligibility()));
            if (r.a() != null && r.a().getStatus() != Attempt.Status.IN_PROGRESS) {
                m.put("receiptCode", r.a().getReceiptCode());
                m.put("submittedLabel", r.a().getSubmittedAt() == null ? "Submitted · waiting for the computer to send it" : "Submitted " + Labels.at(r.a().getSubmittedAt()));
            }
            Row next = c.getMovedToCandidateId() == null ? null : byCandidate.get(c.getMovedToCandidateId());
            if (next != null) m.put("makeup", Map.of("slotId", next.s().getId(), "label", Labels.at(next.s().getStartsAt()), "kind", next.s().getKind().name()));
            boolean upcoming = s.getEndsAt().isAfter(now) && (state.equals("SEATED") || state.equals("SEAT_TO_FOLLOW") || state.equals("NOT_ELIGIBLE"));
            m.put("next", upcoming && !nextSet);
            if (upcoming) nextSet = true;
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("semester", Map.of("id", sem.id(), "label", SemesterDirectory.label(sem)));
        out.put("eligible", !anyNotPaid);
        out.put("notice", anyNotPaid ? "Pay your " + SemesterDirectory.label(sem) + " fee to get your exam slip and a seat." : null);
        out.put("items", items);
        boolean any = rows.stream().anyMatch(r -> r.c().booked() && r.c().eligible());
        out.put("slip", Map.of("available", any, "reason", any ? "" : anyNotPaid ? "Available after payment" : "No exam is timetabled for you yet"));
        return out;
    }

    List<Row> slipRows(UUID studentId, UUID semesterId) {
        // An exam she is writing stays on the slip (sign-in marks her present): after a power cut or a move she signs in again with its code.
        return rows(studentId, semesterId).stream().filter(r -> r.c().booked() && r.c().eligible() && (r.c().getAttendance() == Candidate.Attendance.NONE
                || (r.a() != null && r.a().getStatus() == Attempt.Status.IN_PROGRESS))).toList();
    }

    void requireEligible(List<Row> rows, UUID studentId, UUID semesterId) {
        if (!rows.isEmpty()) return;
        boolean notPaid = rows(studentId, semesterId).stream().anyMatch(r -> r.c().booked() && r.c().getEligibility() == Candidate.Eligibility.NOT_PAID);
        if (notPaid) throw new ApiException(HttpStatus.CONFLICT, "not_eligible", "Pay your " + calendar.label(semesterId)
                + " fee first. Your slip and seat follow within a day.");
        throw new ApiException(HttpStatus.NOT_FOUND, "no_exams", "No exam is timetabled for you yet. Your slip appears when the timetable is published.");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> slip(StudentRef me, UUID semesterId) {
        SemesterItem sem = calendar.require(semesterId);
        List<Row> rows = slipRows(me.id(), sem.id());
        requireEligible(rows, me.id(), sem.id());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            boolean seatShown = r.c().seated() && r.c().getSlipIssuedAt() != null;
            m.put("course", Map.of("code", r.s().getCourseCode(), "title", r.s().getCourseTitle()));
            m.put("mode", r.s().getMode().name());
            m.put("label", Labels.when(r.s().getStartsAt(), r.s().getEndsAt()));
            m.put("centre", r.c().getCentreName());
            m.put("room", seatShown && r.st() != null ? r.st().getRoomName() : null);
            m.put("seat", seatShown ? r.c().getSeat() : null);
            m.put("slipCode", r.s().cbt() ? slips.code(r.c()) : null);
            out.add(m);
        }
        return Map.of("student", Map.of("fullName", me.fullName(), "matricNumber", me.matricNumber(), "centre", me.centreName() == null ? "" : me.centreName()),
                "semesterLabel", SemesterDirectory.label(sem), "rows", out,
                "notes", List.of("Bring this slip and a photo ID. Arrive 30 minutes early.", "Sign in at your seat with your matric number and the slip code of that exam.",
                        "Keep your slip code private."));
    }

    @Transactional(readOnly = true)
    public byte[] slipPdf(StudentRef me, UUID semesterId) {
        SemesterItem sem = calendar.require(semesterId);
        List<Row> rows = slipRows(me.id(), sem.id());
        requireEligible(rows, me.id(), sem.id());
        return slips.pdf(me.fullName(), me.matricNumber(), me.centreName() == null ? "" : me.centreName(), SemesterDirectory.label(sem),
                rows.stream().map(r -> new Slips.Row(r.c(), r.s(), r.st())).toList());
    }

    /** The slip attached to the seats-ready email (no access check: called by the seating service). */
    public byte[] slipPdfFor(UUID studentId, UUID semesterId, String fullName, String matric, String centre) {
        List<Row> rows = slipRows(studentId, semesterId);
        return slips.pdf(fullName, matric, centre, calendar.label(semesterId), rows.stream().map(r -> new Slips.Row(r.c(), r.s(), r.st())).toList());
    }
}
