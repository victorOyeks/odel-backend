package com.odel.cbt.service;

import java.util.*;

/** Seat labels: the room's letter (rooms of a centre in name order: A, B, C…) and a two-digit number, A-01 … A-40 (pure). */
public final class SeatLabels {
    private SeatLabels() {}

    public static String letter(int index) {
        StringBuilder sb = new StringBuilder();
        int i = index;
        do {
            sb.insert(0, (char) ('A' + i % 26));
            i = i / 26 - 1;
        } while (i >= 0);
        return sb.toString();
    }

    public static String label(String letter, int n) {
        return letter + "-" + (n < 10 ? "0" + n : Integer.toString(n));
    }

    /** Every seat of a room with {@code count} computers (or seats for paper). */
    public static List<String> all(String letter, int count) {
        List<String> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) out.add(label(letter, i));
        return out;
    }

    /** The working seats in order: every seat less the out-of-order ones. */
    public static List<String> working(String letter, int count, Set<String> outOfOrder) {
        return all(letter, count).stream().filter(s -> outOfOrder == null || !outOfOrder.contains(s)).toList();
    }

    /** "a-7" → "A-07"; null when it is not a seat label. */
    public static String normalise(String s) {
        if (s == null) return null;
        var m = java.util.regex.Pattern.compile("^\\s*([A-Za-z]{1,2})\\s*-?\\s*(\\d{1,3})\\s*$").matcher(s);
        if (!m.matches()) return null;
        return label(m.group(1).toUpperCase(Locale.ROOT), Integer.parseInt(m.group(2)));
    }
}
