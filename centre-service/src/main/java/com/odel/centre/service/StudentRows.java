package com.odel.centre.service;

import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;

/**
 * A centre's students joined from four services (student, registration, payment, reporting) and the pure rules on them: search,
 * filters, sort, paging and the chip counts (CD-02, CD-02c). Kept free of I/O so 3,500 students can be timed in a unit test.
 */
public final class StudentRows {
    private StudentRows() {}

    public record Row(UUID studentId, UUID userId, String fullName, String firstName, String matricNumber, String email, UUID programmeId,
                      String programmeCode, String programmeName, int level, String status, boolean registered, int courses, int units,
                      String fee, Instant lastActiveAt, Boolean inactive, Integer daysInactive, Integer attendancePercent) {
        public boolean paid() {
            return "PAID".equals(fee);
        }
    }

    /** The list's question. Every field optional. */
    public record Query(String q, UUID programmeId, Integer level, String registration, String fee, String activity, String sort, Set<UUID> ids) {
        public static Query all() {
            return new Query(null, null, null, null, null, null, null, null);
        }
    }

    public record Counts(int all, int inactive, int notPaid, int notRegistered, int paid, int registered, int active) {}

    public static List<Row> filter(List<Row> rows, Query q) {
        Predicate<Row> p = r -> true;
        if (q.ids() != null && !q.ids().isEmpty()) p = p.and(r -> q.ids().contains(r.studentId()));
        if (q.q() != null && !q.q().isBlank()) {
            String needle = q.q().trim().toLowerCase(Locale.ROOT);
            p = p.and(r -> contains(r.fullName(), needle) || contains(r.matricNumber(), needle));
        }
        if (q.programmeId() != null) p = p.and(r -> q.programmeId().equals(r.programmeId()));
        if (q.level() != null) p = p.and(r -> r.level() == q.level());
        if (q.registration() != null && !q.registration().isBlank()) {
            String v = q.registration().toUpperCase(Locale.ROOT);
            if (v.equals("REGISTERED")) p = p.and(Row::registered);
            else if (v.equals("NOT_REGISTERED")) p = p.and(r -> !r.registered());
            else throw bad("registration", "Use REGISTERED or NOT_REGISTERED.");
        }
        if (q.fee() != null && !q.fee().isBlank()) {
            String v = q.fee().toUpperCase(Locale.ROOT);
            switch (v) {
                case "PAID" -> p = p.and(Row::paid);
                case "NOT_PAID" -> p = p.and(r -> !r.paid());
                case "CONFIRMING" -> p = p.and(r -> "CONFIRMING".equals(r.fee()));
                default -> throw bad("fee", "Use PAID, NOT_PAID or CONFIRMING.");
            }
        }
        if (q.activity() != null && !q.activity().isBlank()) {
            String v = q.activity().toUpperCase(Locale.ROOT);
            if (v.equals("INACTIVE")) p = p.and(r -> Boolean.TRUE.equals(r.inactive()));
            else if (v.equals("ACTIVE")) p = p.and(r -> Boolean.FALSE.equals(r.inactive()));
            else throw bad("activity", "Use ACTIVE or INACTIVE.");
        }
        List<Row> out = new ArrayList<>();
        for (Row r : rows) if (p.test(r)) out.add(r);
        out.sort(comparator(q.sort()));
        return out;
    }

    static Comparator<Row> comparator(String sort) {
        Comparator<Row> byName = Comparator.comparing((Row r) -> r.fullName() == null ? "" : r.fullName(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(r -> r.matricNumber() == null ? "" : r.matricNumber());
        if (sort == null || sort.isBlank() || sort.equalsIgnoreCase("name")) return byName;
        return switch (sort.toLowerCase(Locale.ROOT)) {
            case "matric" -> Comparator.comparing((Row r) -> r.matricNumber() == null ? "" : r.matricNumber()).thenComparing(byName);
            // Least active first: never active, then the oldest last activity.
            case "lastactive" -> Comparator.comparing((Row r) -> r.lastActiveAt() == null ? Instant.EPOCH : r.lastActiveAt()).thenComparing(byName);
            // Lowest attendance first; unknown last.
            case "attendance" -> Comparator.comparing((Row r) -> r.attendancePercent() == null ? Integer.MAX_VALUE : r.attendancePercent()).thenComparing(byName);
            default -> throw bad("sort", "Use name, matric, lastActive or attendance.");
        };
    }

    public static Counts counts(List<Row> rows) {
        int inactive = 0, notPaid = 0, notRegistered = 0, active = 0;
        for (Row r : rows) {
            if (Boolean.TRUE.equals(r.inactive())) inactive++;
            if (Boolean.FALSE.equals(r.inactive())) active++;
            if (!r.paid()) notPaid++;
            if (!r.registered()) notRegistered++;
        }
        return new Counts(rows.size(), inactive, notPaid, notRegistered, rows.size() - notPaid, rows.size() - notRegistered, active);
    }

    public static <T> List<T> page(List<T> rows, int page, int size) {
        int from = Math.min(rows.size(), Math.max(0, page) * size);
        return rows.subList(from, Math.min(rows.size(), from + size));
    }

    /** "Showing 1–25 of 412"; "Showing 0 of 0". */
    public static String showing(int page, int size, int total) {
        if (total == 0) return "Showing 0 of 0";
        int from = Math.min(total, page * size + 1);
        int to = Math.min(total, page * size + size);
        if (from > total) return "Showing 0 of " + total;
        return "Showing " + from + "–" + to + " of " + total;
    }

    private static boolean contains(String s, String needle) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static com.odel.common.ApiException bad(String field, String message) {
        return com.odel.common.ApiException.fields(org.springframework.http.HttpStatus.BAD_REQUEST, "invalid", "Check the filters.", Map.of(field, message));
    }
}
