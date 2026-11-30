package com.odel.assessment.service;

import java.util.*;

/**
 * The similarity check. A text is cut into words, and every run of 5 words (a shingle) is hashed. The share of an upload's shingles
 * that also appear in other work is its similarity percent; runs of matching shingles are the matching passages.
 */
public final class Originality {
    static final int SHINGLE_WORDS = 5;
    static final int PASSAGE_MIN_WORDS = 8;
    static final int MAX_PASSAGES = 5;

    private Originality() {}

    /** The words of a text in lower case: letters and digits only. */
    public static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) {
                out.add(word);
            }
        }
        return out;
    }

    /** One hash per 5-word run, in order (a text of fewer than 5 words has none). */
    public static long[] shingles(List<String> words) {
        int count = Math.max(0, words.size() - SHINGLE_WORDS + 1);
        long[] hashes = new long[count];
        for (int start = 0; start < count; start++) {
            String run = String.join(" ", words.subList(start, start + SHINGLE_WORDS));
            hashes[start] = hash(run);
        }
        return hashes;
    }

    /** The distinct hashes of a text. */
    public static Set<Long> distinct(long[] hashes) {
        Set<Long> out = new HashSet<>();
        for (long hash : hashes) {
            out.add(hash);
        }
        return out;
    }

    /** matched of total as a whole percent (0 when there is nothing to compare). */
    public static int percent(int matched, int total) {
        if (total == 0) {
            return 0;
        }
        return (int) Math.round(matched * 100.0 / total);
    }

    /** 64-bit FNV-1a: fast, and collisions between 5-word runs are vanishingly rare. */
    static long hash(String text) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < text.length(); i++) {
            hash ^= text.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    /** The stretches of the text (at least 8 words) whose 5-word runs all appear in the other work. */
    public static List<String> passages(String text, Set<Long> otherHashes) {
        List<String> words = words(text);
        long[] hashes = shingles(words);
        boolean[] covered = coveredWords(words.size(), hashes, otherHashes);
        List<String> out = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= words.size(); i++) {
            boolean inside = i < words.size() && covered[i];
            if (inside && start < 0) {
                start = i;
            }
            if (!inside && start >= 0) {
                if (i - start >= PASSAGE_MIN_WORDS && out.size() < MAX_PASSAGES) {
                    out.add(String.join(" ", words.subList(start, i)));
                }
                start = -1;
            }
        }
        return out;
    }

    private static boolean[] coveredWords(int wordCount, long[] hashes, Set<Long> otherHashes) {
        boolean[] covered = new boolean[wordCount];
        for (int start = 0; start < hashes.length; start++) {
            if (!otherHashes.contains(hashes[start])) {
                continue;
            }
            for (int word = start; word < start + SHINGLE_WORDS; word++) {
                covered[word] = true;
            }
        }
        return covered;
    }
}
