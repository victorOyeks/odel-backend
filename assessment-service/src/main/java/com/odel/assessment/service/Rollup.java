package com.odel.assessment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The coursework (CA) roll-up. Each assessment counts for its weight; a student's share of it is her mark over the assessment's total
 * marks times the weight. The weights must add up to the course's CA total.
 */
public final class Rollup {
    private Rollup() {}

    /** One assessment in the roll-up. */
    public record Column(UUID assessmentId, BigDecimal weight, BigDecimal totalMarks) {}

    /** What one mark counts for in the CA (2 decimals); nothing counts for nothing. */
    public static BigDecimal counts(Column column, BigDecimal mark) {
        if (mark == null || column.weight() == null || column.totalMarks() == null || column.totalMarks().signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal share = mark.multiply(column.weight()).divide(column.totalMarks(), 6, RoundingMode.HALF_UP);
        return share.setScale(2, RoundingMode.HALF_UP);
    }

    /** A student's CA: the sum of what each of her marks counts for (missing marks count 0). */
    public static BigDecimal ca(List<Column> columns, Map<UUID, BigDecimal> marks) {
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        for (Column column : columns) {
            total = total.add(counts(column, marks.get(column.assessmentId())));
        }
        return total;
    }

    /** The sum of the weights given (assessments without a weight count nothing). */
    public static BigDecimal weightsTotal(List<Column> columns) {
        BigDecimal total = BigDecimal.ZERO;
        for (Column column : columns) {
            if (column.weight() != null) {
                total = total.add(column.weight());
            }
        }
        return total;
    }

    /** True when the weights add up to exactly the CA total. */
    public static boolean weightsAddUp(List<Column> columns, int caTotal) {
        return weightsTotal(columns).compareTo(BigDecimal.valueOf(caTotal)) == 0;
    }

    /** A late submission loses its penalty percent of the total marks; never below zero. */
    public static BigDecimal latePenalty(BigDecimal totalMarks, Integer penaltyPercent) {
        if (penaltyPercent == null || penaltyPercent <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal penalty = totalMarks.multiply(BigDecimal.valueOf(penaltyPercent)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return penalty;
    }

    /** The mark after the late penalty, never below zero. */
    public static BigDecimal afterPenalty(BigDecimal mark, BigDecimal penalty) {
        BigDecimal result = mark.subtract(penalty);
        if (result.signum() < 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return result.setScale(2, RoundingMode.HALF_UP);
    }
}
