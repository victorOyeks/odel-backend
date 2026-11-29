package com.odel.cbt.service;

import java.util.*;

/** Answer-sync bookkeeping (pure): how far every seq is in, and which seqs are missing below what the browser says it has. */
public final class SyncRules {
    private SyncRules() {}

    /** The highest n such that every seq 1…n is stored, walking up from {@code from} over the stored seqs above it (sorted). */
    public static int ackedThrough(int from, List<Integer> storedAbove) {
        int n = from;
        for (int s : storedAbove) {
            if (s == n + 1) n = s;
            else if (s > n + 1) break;
        }
        return n;
    }

    /** Gaps between ackedThrough+1 and upTo, as ranges "5-7" or "9"; at most {@code max} ranges. */
    public static List<String> missing(int ackedThrough, int upTo, Collection<Integer> storedAbove, int max) {
        List<String> out = new ArrayList<>();
        Set<Integer> have = new HashSet<>(storedAbove);
        int s = ackedThrough + 1;
        while (s <= upTo && out.size() < max) {
            if (have.contains(s)) {
                s++;
                continue;
            }
            int e = s;
            while (e + 1 <= upTo && !have.contains(e + 1)) e++;
            out.add(s == e ? Integer.toString(s) : s + "-" + e);
            s = e + 1;
        }
        return out;
    }
}
