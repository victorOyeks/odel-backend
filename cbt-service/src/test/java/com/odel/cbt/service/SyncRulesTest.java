package com.odel.cbt.service;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class SyncRulesTest {
    @Test
    void ackedThroughWalksOnlyOverAnUnbrokenRun() {
        assertThat(SyncRules.ackedThrough(0, List.of(1, 2, 3, 5, 6))).isEqualTo(3);
        assertThat(SyncRules.ackedThrough(3, List.of(4, 5, 6))).isEqualTo(6);
        assertThat(SyncRules.ackedThrough(3, List.of(5, 6))).isEqualTo(3);
        assertThat(SyncRules.ackedThrough(0, List.of())).isZero();
    }

    @Test
    void missingGapsAreRanges() {
        assertThat(SyncRules.missing(3, 10, List.of(5, 6, 9), 50)).containsExactly("4", "7-8", "10");
        assertThat(SyncRules.missing(10, 10, List.of(), 50)).isEmpty();
        assertThat(SyncRules.missing(0, 1000, List.of(2, 4, 6, 8, 10), 3)).hasSize(3);
    }

    /**
     * The server's rules in memory (stored once per seq; the highest seq per question wins), fed a browser's outbox replayed, shuffled
     * and duplicated: the result is always the browser's last answer per question, and each seq is stored once.
     */
    @Test
    void replaysAndOutOfOrderBatchesNeverDuplicateOrLose() {
        Random r = new Random(7);
        for (int round = 0; round < 200; round++) {
            List<int[]> outbox = new ArrayList<>(); // {seq, question, value}
            Map<Integer, Integer> truth = new HashMap<>();
            for (int seq = 1; seq <= 60; seq++) {
                int q = r.nextInt(40), v = r.nextInt(4);
                outbox.add(new int[]{seq, q, v});
                truth.put(q, v);
            }
            List<int[]> wire = new ArrayList<>(outbox);
            for (int i = 0; i < 30; i++) wire.add(outbox.get(r.nextInt(outbox.size()))); // replays
            Collections.shuffle(wire, r);
            Set<Integer> stored = new HashSet<>();
            Map<Integer, int[]> answers = new HashMap<>();
            for (int[] e : wire) {
                if (!stored.add(e[0])) continue;              // on conflict (attempt, seq) do nothing
                int[] cur = answers.get(e[1]);
                if (cur == null || cur[0] < e[0]) answers.put(e[1], e); // where answers.seq < excluded.seq
            }
            assertThat(stored).hasSize(60);
            assertThat(SyncRules.ackedThrough(0, stored.stream().sorted().toList())).isEqualTo(60);
            Map<Integer, Integer> got = new HashMap<>();
            answers.forEach((q, e) -> got.put(q, e[2]));
            assertThat(got).isEqualTo(truth);
        }
    }
}
