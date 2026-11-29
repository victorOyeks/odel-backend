package com.odel.exam.service;

import com.odel.exam.service.Model.PaperItem;
import com.odel.exam.service.Model.Rule;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Draws a candidate's paper from the questions an exam may use. Deterministic: the same exam seed, pool and candidate key always give
 * the same paper; different candidates get different draws. Section A: per rule (topic × difficulty, optionally one objective type)
 * the questions are shuffled with the candidate's own random sequence and the first N taken; then the whole section is shuffled when
 * "shuffle questions" is on, and each question's options when "shuffle options" is on (true/false keeps True, False). Section B: the
 * chosen theory questions, the same for everyone, in the order chosen.
 */
public final class PaperDrawer {
    private PaperDrawer() {}

    public static final List<String> DIFFICULTIES = List.of("EASY", "MEDIUM", "HARD");

    /** A question as the draw sees it. */
    public record Drawable(UUID id, int number, String type, UUID topicId, String difficulty, double marks, List<String> optionIds) {
        public boolean objective() {
            return !"THEORY".equals(type);
        }
    }

    public record Settings(long seed, boolean shuffleQuestions, boolean shuffleOptions) {}

    /** A rule the pool cannot meet: wanted more than available for that topic, difficulty (and type). */
    public record Shortage(UUID topicId, String type, String difficulty, int wanted, int available) {}

    public static List<Drawable> candidates(List<Drawable> pool, UUID topicId, String type, String difficulty) {
        return pool.stream().filter(d -> d.objective() && d.topicId().equals(topicId) && d.difficulty().equals(difficulty)
                        && (type == null || type.equals(d.type())))
                .sorted(Comparator.comparingInt(Drawable::number)).toList();
    }

    public static List<Shortage> check(List<Drawable> pool, List<Rule> rules) {
        List<Shortage> out = new ArrayList<>();
        for (Rule r : rules) {
            int[] wanted = {r.easy(), r.medium(), r.hard()};
            for (int i = 0; i < 3; i++) {
                if (wanted[i] <= 0) continue;
                int available = candidates(pool, r.topicId(), r.type(), DIFFICULTIES.get(i)).size();
                if (available < wanted[i]) out.add(new Shortage(r.topicId(), r.type(), DIFFICULTIES.get(i), wanted[i], available));
            }
        }
        return out;
    }

    /** The rule-cells whose candidate questions do not all carry the same marks (every paper must total the same). */
    public static List<String> unevenMarks(List<Drawable> pool, List<Rule> rules) {
        List<String> out = new ArrayList<>();
        for (Rule r : rules) {
            int[] wanted = {r.easy(), r.medium(), r.hard()};
            for (int i = 0; i < 3; i++) {
                if (wanted[i] <= 0) continue;
                List<Drawable> c = candidates(pool, r.topicId(), r.type(), DIFFICULTIES.get(i));
                if (c.stream().map(Drawable::marks).distinct().count() > 1) out.add(r.topicId() + "|" + DIFFICULTIES.get(i));
            }
        }
        return out;
    }

    public static List<PaperItem> draw(List<Drawable> pool, List<Rule> rules, List<UUID> theoryIds, Settings s, String candidateKey) {
        SplittableRandom rng = new SplittableRandom(mix(s.seed(), candidateKey));
        List<Drawable> sectionA = new ArrayList<>();
        Set<UUID> taken = new HashSet<>();
        for (Rule r : rules) {
            int[] wanted = {r.easy(), r.medium(), r.hard()};
            for (int i = 0; i < 3; i++) {
                if (wanted[i] <= 0) continue;
                List<Drawable> c = new ArrayList<>(candidates(pool, r.topicId(), r.type(), DIFFICULTIES.get(i)));
                c.removeIf(d -> taken.contains(d.id()));
                shuffle(c, rng);
                for (int k = 0; k < Math.min(wanted[i], c.size()); k++) {
                    sectionA.add(c.get(k));
                    taken.add(c.get(k).id());
                }
            }
        }
        if (s.shuffleQuestions()) shuffle(sectionA, rng);
        List<PaperItem> out = new ArrayList<>();
        int n = 1;
        for (Drawable d : sectionA) {
            List<String> opts = new ArrayList<>(d.optionIds() == null ? List.of() : d.optionIds());
            if (s.shuffleOptions() && !"TRUE_FALSE".equals(d.type())) shuffle(opts, rng);
            out.add(new PaperItem(d.id(), n++, "A", opts));
        }
        Map<UUID, Drawable> byId = new HashMap<>();
        for (Drawable d : pool) byId.put(d.id(), d);
        for (UUID t : theoryIds) {
            if (byId.containsKey(t)) out.add(new PaperItem(t, n++, "B", List.of()));
        }
        return out;
    }

    static <T> void shuffle(List<T> list, SplittableRandom rng) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            T tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
        }
    }

    /** The candidate's own random sequence: SHA-256 of the exam seed and the candidate key. */
    static long mix(long seed, String key) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(ByteBuffer.allocate(8).putLong(seed).array());
            md.update(key.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(md.digest()).getLong();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
