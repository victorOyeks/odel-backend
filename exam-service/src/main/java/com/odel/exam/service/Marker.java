package com.odel.exam.service;

import java.util.*;

/**
 * Marking rules. Objective: single and true/false are right when the one chosen option is the correct one; several-answers is
 * all-or-nothing (exactly the correct options). Blank scores 0. Theory: of the answers a candidate wrote, the best N count.
 */
public final class Marker {
    private Marker() {}

    public static boolean right(Collection<String> correct, Collection<String> chosen) {
        if (chosen == null || chosen.isEmpty() || correct == null || correct.isEmpty()) return false;
        return new HashSet<>(correct).equals(new HashSet<>(chosen));
    }

    /** The sum of the best n marks (unmarked answers count 0 until marked). */
    public static double bestOf(List<Double> marks, int n) {
        return marks.stream().map(m -> m == null ? 0.0 : m).sorted(Comparator.reverseOrder()).limit(Math.max(0, n)).mapToDouble(Double::doubleValue).sum();
    }

    /** "C-4471": a candidate code, unique in the exam, hides names while marking. */
    public static String candidateCode(Set<String> used, SplittableRandom rng) {
        for (int i = 0; i < 10_000; i++) {
            String c = "C-" + (1000 + rng.nextInt(9000));
            if (used.add(c)) return c;
        }
        for (int i = 10_000; ; i++) {
            String c = "C-" + i;
            if (used.add(c)) return c;
        }
    }

    public static int words(String text) {
        if (text == null || text.isBlank()) return 0;
        return text.trim().split("\\s+").length;
    }
}
