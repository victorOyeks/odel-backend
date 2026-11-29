package com.odel.cbt.service;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.entity.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Response shapes and the plain-English states shared by the timetable, seats, console and student views. */
public final class Views {
    private Views() {}

    /** A candidate's state now (docs: Candidate.state). */
    public static String state(Candidate c, Attempt a, Sitting st, Instant now, int offlineSeconds) {
        if (c.getStatus() == Candidate.Status.MOVED) return "MOVED";
        if (c.getStatus() == Candidate.Status.WITHDRAWN) return "WITHDRAWN";
        if (a != null) {
            if (a.getStatus() == Attempt.Status.SUBMITTED) return "SUBMITTED";
            if (a.getStatus() == Attempt.Status.AWAITING_SYNC) return "AWAITING_SYNC";
            if (st == null || !st.started()) return "SIGNED_IN";
            if (a.getPausedAt() != null) return "PAUSED";
            if (Duration.between(a.getLastContactAt(), now).getSeconds() > offlineSeconds) return "OFFLINE";
            if (st.getPausedAt() != null) return "PAUSED";
            return "WRITING";
        }
        if (c.getAttendance() == Candidate.Attendance.ABSENT) return "ABSENT";
        if (c.getAttendance() == Candidate.Attendance.PRESENT) return "PRESENT";
        if (!c.eligible()) return "NOT_ELIGIBLE";
        if (!c.seated()) return "SEAT_TO_FOLLOW";
        return "SEATED";
    }

    public static String eligibilityLabel(Candidate.Eligibility e) {
        return switch (e) {
            case ELIGIBLE -> "Eligible";
            case NOT_PAID -> "Fee not paid";
            case NOT_REGISTERED -> "Not registered for the course";
        };
    }

    public static CandidateView candidate(Candidate c, Attempt a, Sitting st, Instant now, int offlineSeconds) {
        return new CandidateView(c.getId(), new StudentInfo(c.getStudentId(), c.getMatricNumber(), c.getFullName()),
                new Ref(c.getCentreId(), c.getCentreName(), c.getCentreCode()), c.getSittingId(), st == null ? null : st.getRoomName(), c.getSeat(),
                c.getEligibility().name(), eligibilityLabel(c.getEligibility()), state(c, a, st, now, offlineSeconds), c.getSlipIssuedAt() != null,
                c.getExtraMinutes(), c.getAbsenceReason(), c.getAbsenceNote(), null, c.getSlotId());
    }

    public static ExamRef exam(ExamSlot s) {
        return new ExamRef(s.getExamId(), s.getExamTitle(), s.getMode().name());
    }

    public static CourseRef course(ExamSlot s) {
        return new CourseRef(s.getCourseId(), s.getCourseCode(), s.getCourseTitle());
    }

    public static String kindLabel(ExamSlot.Kind k) {
        return switch (k) {
            case REGULAR -> "Exam";
            case SPECIAL -> "Special slot";
            case MAKEUP -> "Make-up";
        };
    }

    public static String absenceLabel(String reason) {
        if (reason == null) return null;
        return switch (reason) {
            case "NO_SHOW" -> "Did not come";
            case "SICK_EVIDENCE_SEEN" -> "Sick · evidence seen";
            case "TURNED_AWAY" -> "Turned away · not eligible";
            default -> "Other";
        };
    }

    public static String incidentLabel(Incident.Kind k) {
        return switch (k) {
            case POWER_CUT -> "Power cut";
            case COMPUTER_FAULT -> "Computer fault";
            case LATE_ARRIVAL -> "Late arrival";
            case MALPRACTICE -> "Suspected malpractice";
            case ILLNESS -> "Candidate unwell";
            case OTHER -> "Other";
            case MOVED -> "Candidate moved";
            case EXTRA_TIME -> "Extra time";
            case PAUSED -> "Room paused";
            case RESUMED -> "Room resumed";
            case ENDED_CANDIDATE -> "Candidate's exam ended";
        };
    }

    public static IncidentView incident(Incident i) {
        return new IncidentView(i.getId(), i.getKind().name(), incidentLabel(i.getKind()), i.getSeat(),
                i.getCandidateId() == null ? null : new Person(i.getCandidateId(), i.getCandidateName()), i.getNote(), i.getAt(), Labels.time(i.getAt()), i.getByName());
    }
}
