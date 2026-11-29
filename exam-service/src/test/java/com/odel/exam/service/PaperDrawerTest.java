package com.odel.exam.service;

import com.odel.exam.service.Model.PaperItem;
import com.odel.exam.service.Model.Rule;
import com.odel.exam.service.PaperDrawer.Drawable;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class PaperDrawerTest {
    static final UUID ARRAYS = UUID.randomUUID(), LISTS = UUID.randomUUID(), TREES = UUID.randomUUID();
    static final String[] DIFF = {"EASY", "MEDIUM", "HARD"};

    /** 120 objective questions over three topics (easy/medium/hard round robin), 3 theory. */
    static List<Drawable> bank() {
        List<Drawable> out = new ArrayList<>();
        UUID[] topics = {ARRAYS, LISTS, TREES};
        for (int i = 1; i <= 120; i++) {
            String type = i % 10 == 0 ? "TRUE_FALSE" : i % 7 == 0 ? "MULTIPLE" : "SINGLE";
            List<String> opts = type.equals("TRUE_FALSE") ? List.of("o1", "o2") : List.of("o1", "o2", "o3", "o4");
            out.add(new Drawable(UUID.nameUUIDFromBytes(("q" + i).getBytes()), i, type, topics[i % 3], DIFF[(i / 3) % 3], 1, opts));
        }
        for (int i = 121; i <= 123; i++) out.add(new Drawable(UUID.nameUUIDFromBytes(("q" + i).getBytes()), i, "THEORY", LISTS, "HARD", 15, List.of()));
        return out;
    }

    static final List<Rule> RULES = List.of(new Rule(ARRAYS, null, 4, 4, 2), new Rule(LISTS, null, 6, 6, 2), new Rule(TREES, null, 6, 6, 4));
    static final List<UUID> THEORY = List.of(UUID.nameUUIDFromBytes("q121".getBytes()), UUID.nameUUIDFromBytes("q122".getBytes()),
            UUID.nameUUIDFromBytes("q123".getBytes()));
    static final PaperDrawer.Settings S = new PaperDrawer.Settings(42L, true, true);

    @Test
    void theSameCandidateAlwaysGetsTheSamePaper() {
        List<PaperItem> a = PaperDrawer.draw(bank(), RULES, THEORY, S, "student-1:0");
        List<PaperItem> b = PaperDrawer.draw(bank(), RULES, THEORY, S, "student-1:0");
        assertThat(a).isEqualTo(b);
        assertThat(a).hasSize(43);
    }

    @Test
    void differentCandidatesGetDifferentPapers() {
        Set<List<UUID>> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            List<UUID> qs = PaperDrawer.draw(bank(), RULES, THEORY, S, "student-" + i + ":0").stream().map(PaperItem::q).toList();
            seen.add(qs);
        }
        assertThat(seen).hasSize(50);
        // A make-up variant is a fresh draw for the same student.
        assertThat(PaperDrawer.draw(bank(), RULES, THEORY, S, "student-1:1")).isNotEqualTo(PaperDrawer.draw(bank(), RULES, THEORY, S, "student-1:0"));
    }

    @Test
    void everyRuleIsMetByTopicAndDifficulty() {
        Map<UUID, Drawable> byId = bank().stream().collect(Collectors.toMap(Drawable::id, d -> d));
        for (int s = 0; s < 20; s++) {
            List<PaperItem> p = PaperDrawer.draw(bank(), RULES, THEORY, S, "s" + s);
            Map<String, Long> counts = p.stream().filter(i -> i.s().equals("A")).map(i -> byId.get(i.q()))
                    .collect(Collectors.groupingBy(d -> d.topicId() + "|" + d.difficulty(), Collectors.counting()));
            for (Rule r : RULES) {
                assertThat(counts.getOrDefault(r.topicId() + "|EASY", 0L)).isEqualTo(r.easy());
                assertThat(counts.getOrDefault(r.topicId() + "|MEDIUM", 0L)).isEqualTo(r.medium());
                assertThat(counts.getOrDefault(r.topicId() + "|HARD", 0L)).isEqualTo(r.hard());
            }
            assertThat(p.stream().map(PaperItem::q).distinct().count()).as("no question twice").isEqualTo(p.size());
            assertThat(p.stream().map(PaperItem::n).toList()).isEqualTo(java.util.stream.IntStream.rangeClosed(1, p.size()).boxed().toList());
        }
    }

    @Test
    void theoryIsTheSameForEveryoneAfterSectionA() {
        List<PaperItem> p = PaperDrawer.draw(bank(), RULES, THEORY, S, "x");
        List<PaperItem> b = p.stream().filter(i -> i.s().equals("B")).toList();
        assertThat(b.stream().map(PaperItem::q).toList()).isEqualTo(THEORY);
        assertThat(b.stream().map(PaperItem::n).toList()).containsExactly(41, 42, 43);
        assertThat(PaperDrawer.draw(bank(), RULES, THEORY, S, "y").stream().filter(i -> i.s().equals("B")).map(PaperItem::q).toList()).isEqualTo(THEORY);
    }

    @Test
    void optionsAreShuffledButTrueFalseIsNot() {
        Map<UUID, Drawable> byId = bank().stream().collect(Collectors.toMap(Drawable::id, d -> d));
        boolean anyShuffled = false;
        for (int s = 0; s < 10; s++) {
            for (PaperItem i : PaperDrawer.draw(bank(), RULES, THEORY, S, "s" + s)) {
                Drawable d = byId.get(i.q());
                if (d.type().equals("THEORY")) continue;
                assertThat(i.o()).containsExactlyInAnyOrderElementsOf(d.optionIds());
                if (d.type().equals("TRUE_FALSE")) assertThat(i.o()).containsExactly("o1", "o2");
                else if (!i.o().equals(d.optionIds())) anyShuffled = true;
            }
        }
        assertThat(anyShuffled).isTrue();
        PaperDrawer.Settings fixed = new PaperDrawer.Settings(42L, false, false);
        for (PaperItem i : PaperDrawer.draw(bank(), RULES, THEORY, fixed, "s")) if (i.s().equals("A")) assertThat(i.o()).isEqualTo(byId.get(i.q()).optionIds());
    }

    @Test
    void anotherExamSeedGivesAnotherPaper() {
        assertThat(PaperDrawer.draw(bank(), RULES, THEORY, new PaperDrawer.Settings(7L, true, true), "s"))
                .isNotEqualTo(PaperDrawer.draw(bank(), RULES, THEORY, S, "s"));
    }

    @Test
    void tooFewQuestionsAreReportedPerCell() {
        // Trees has 40 questions (13–14 per difficulty); ask for 20 hard.
        List<PaperDrawer.Shortage> s = PaperDrawer.check(bank(), List.of(new Rule(TREES, null, 1, 1, 20), new Rule(ARRAYS, null, 2, 0, 0)));
        assertThat(s).hasSize(1);
        assertThat(s.get(0).difficulty()).isEqualTo("HARD");
        assertThat(s.get(0).wanted()).isEqualTo(20);
        assertThat(s.get(0).available()).isLessThan(20);
        assertThat(PaperDrawer.check(bank(), RULES)).isEmpty();
    }

    @Test
    void aRuleCanAskForOneTypeOnly() {
        List<Rule> tf = List.of(new Rule(ARRAYS, "TRUE_FALSE", 1, 1, 1));
        Map<UUID, Drawable> byId = bank().stream().collect(Collectors.toMap(Drawable::id, d -> d));
        List<PaperItem> p = PaperDrawer.draw(bank(), tf, List.of(), S, "s");
        assertThat(p).hasSize(3).allSatisfy(i -> assertThat(byId.get(i.q()).type()).isEqualTo("TRUE_FALSE"));
    }

    @Test
    void unevenMarksAreFound() {
        List<Drawable> b = new ArrayList<>(bank());
        Drawable first = b.stream().filter(d -> d.topicId().equals(ARRAYS) && d.difficulty().equals("EASY") && d.objective()).findFirst().orElseThrow();
        b.set(b.indexOf(first), new Drawable(first.id(), first.number(), first.type(), first.topicId(), first.difficulty(), 2, first.optionIds()));
        assertThat(PaperDrawer.unevenMarks(b, RULES)).containsExactly(ARRAYS + "|EASY");
        assertThat(PaperDrawer.unevenMarks(bank(), RULES)).isEmpty();
    }
}
