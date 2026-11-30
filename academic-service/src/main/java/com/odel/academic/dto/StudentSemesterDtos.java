package com.odel.academic.dto;

import com.odel.academic.dto.CloseDtos.SemesterRef;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** B11: the student's "Semester closed" card on her home page. */
public final class StudentSemesterDtos {
    private StudentSemesterDtos() {}

    /** standing GOOD, PROBATION or WITHDRAW, with standingLabel in words; null figures while her results are held or not out. */
    public record CardResults(UUID semesterId, BigDecimal gpa, BigDecimal cgpa, String standing, String standingLabel) {}

    public record NextRegistration(SemesterRef semester, LocalDate opensOn, LocalDate closesOn, BigDecimal fee, String feeLabel) {}

    /** statementPath: her latest released statement (download); progressPath: the results progress page. */
    public record Graduated(String programme, String message, String statementPath, String progressPath) {}

    /** state GRADUATED, CLOSED (her latest semester is closed) or NONE (nothing closed yet). */
    public record SemesterCard(
            String state,
            String status,
            SemesterRef semester,
            CardResults results,
            List<String> carryOvers,
            NextRegistration next,
            Graduated graduated,
            String message) {}
}
