package com.odel.academic.service;

import com.odel.academic.dto.CloseDtos.Outcome;
import com.odel.academic.dto.CloseDtos.StudentRef;

/**
 * B11: what happens to one student when the next session starts, from her latest published semester of the session that ended.
 * In good standing below the programme's final level: up one level (+100). On probation or advised to withdraw: stays, with a note.
 * Eligible to graduate: GRADUATED. At the final level but not yet eligible: stays. No published results: stays.
 */
public final class PromotionRules {
    private PromotionRules() {}

    public enum Kind { PROMOTE, STAY, GRADUATE }

    /** toStatus is the student's status after the change (GRADUATED, or her status as it is). */
    public record Decision(Kind kind, int fromLevel, int toLevel, String fromStatus, String toStatus, String reason) {
        public boolean changes() {
            return fromLevel != toLevel || !fromStatus.equals(toStatus);
        }
    }

    /** The decision for one student; null when she is left out (already graduated). */
    public static Decision decide(StudentRef student, Outcome outcome, int finalLevel, String sessionName) {
        String status = student.status();
        int level = student.level();
        if ("GRADUATED".equals(status)) {
            return null;
        }
        if ("SUSPENDED".equals(status)) {
            return stay(student, "Suspended: stays at " + level + "L");
        }
        if (outcome == null) {
            return stay(student, "No published results in " + sessionName + ": stays at " + level + "L");
        }
        if ("ELIGIBLE".equals(outcome.graduation())) {
            String reason = "Eligible to graduate";
            if (outcome.degreeClass() != null) {
                reason = "Eligible to graduate · " + outcome.degreeClass();
            }
            return new Decision(Kind.GRADUATE, level, level, status, "GRADUATED", reason);
        }
        if ("PROBATION".equals(outcome.standing())) {
            return stay(student, "On probation: stays at " + level + "L");
        }
        if ("WITHDRAW".equals(outcome.standing())) {
            return stay(student, "Advised to withdraw: stays at " + level + "L");
        }
        if (finalLevel > 0 && level >= finalLevel) {
            return stay(student, "Final level, not yet eligible to graduate" + reasons(outcome) + ": stays at " + level + "L");
        }
        return new Decision(Kind.PROMOTE, level, level + 100, status, status, null);
    }

    private static Decision stay(StudentRef student, String reason) {
        return new Decision(Kind.STAY, student.level(), student.level(), student.status(), student.status(), reason);
    }

    private static String reasons(Outcome outcome) {
        if (outcome.graduationReasons() == null || outcome.graduationReasons().isEmpty()) {
            return "";
        }
        return " (" + String.join("; ", outcome.graduationReasons()) + ")";
    }
}
