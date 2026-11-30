package com.odel.cbt.service;

import java.util.*;

/**
 * Pure rules for out-of-order seats (B7 CD-04b, CD-04d, CD-04g): what changed between two out-of-order sets, the set after a seat is
 * back in service, the set after a check.
 */
public final class SeatFaultRules {
    private SeatFaultRules() {}

    public record Diff(SortedSet<String> added, SortedSet<String> removed) {}

    public static Diff diff(Collection<String> before, Collection<String> after) {
        SortedSet<String> added = new TreeSet<>(after);
        added.removeAll(before);
        SortedSet<String> removed = new TreeSet<>(before);
        removed.removeAll(after);
        return new Diff(added, removed);
    }

    /** The set once this seat works again; empty Optional when the seat was not out of service. */
    public static Optional<SortedSet<String>> backInService(Collection<String> outOfOrder, String seat) {
        if (seat == null || !outOfOrder.contains(seat)) return Optional.empty();
        SortedSet<String> s = new TreeSet<>(outOfOrder);
        s.remove(seat);
        return Optional.of(s);
    }

    /** A check never puts a computer back by itself (that is "back in service", with who and when): it only adds the faulty seats. */
    public static SortedSet<String> afterCheck(Collection<String> outOfOrder, boolean allWorking, Collection<String> faulty) {
        SortedSet<String> s = new TreeSet<>(outOfOrder);
        if (!allWorking && faulty != null) s.addAll(faulty);
        return s;
    }

    /** "3 of 40 out of service" style working count for a room's computers. */
    public static int working(int computers, Collection<String> outOfOrder) {
        return Math.max(0, computers - outOfOrder.size());
    }
}
