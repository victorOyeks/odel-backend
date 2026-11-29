package com.odel.exam.service;

import com.odel.exam.entity.PoolQuestion;
import com.odel.exam.service.Model.Answer;
import com.odel.exam.service.Model.Option;
import com.odel.exam.service.Model.PaperItem;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class MarkingRulesTest {
    static PoolQuestion q(UUID id, String type, double marks, List<Option> options) {
        PoolQuestion p = new PoolQuestion();
        p.setQuestionId(id);
        p.setType(type);
        p.setMarks(marks);
        p.setText("Q");
        p.setOptions(options == null ? null : JsonText.write(options));
        return p;
    }

    @Test
    void singleAndTrueFalseAreRightOnlyWithTheCorrectOption() {
        assertThat(Marker.right(List.of("o2"), List.of("o2"))).isTrue();
        assertThat(Marker.right(List.of("o2"), List.of("o1"))).isFalse();
        assertThat(Marker.right(List.of("o2"), List.of())).isFalse();
        assertThat(Marker.right(List.of("o2"), null)).isFalse();
    }

    @Test
    void severalAnswersIsAllOrNothing() {
        assertThat(Marker.right(List.of("o1", "o3"), List.of("o3", "o1"))).isTrue();
        assertThat(Marker.right(List.of("o1", "o3"), List.of("o1"))).isFalse();
        assertThat(Marker.right(List.of("o1", "o3"), List.of("o1", "o2", "o3"))).isFalse();
    }

    @Test
    void theBestTheoryAnswersCount() {
        assertThat(Marker.bestOf(Arrays.asList(9.0, 14.0, 11.5), 2)).isEqualTo(25.5);
        assertThat(Marker.bestOf(Arrays.asList(9.0, null), 2)).isEqualTo(9.0);
        assertThat(Marker.bestOf(List.of(), 2)).isZero();
    }

    @Test
    void aScriptIsMarkedAgainstTheFrozenQuestions() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), t1 = UUID.randomUUID(), t2 = UUID.randomUUID();
        Map<UUID, PoolQuestion> pool = new HashMap<>();
        pool.put(a, q(a, "SINGLE", 1, List.of(new Option("o1", "x", false), new Option("o2", "y", true))));
        pool.put(b, q(b, "MULTIPLE", 2, List.of(new Option("o1", "x", true), new Option("o2", "y", false), new Option("o3", "z", true))));
        pool.put(c, q(c, "TRUE_FALSE", 1, List.of(new Option("o1", "True", true), new Option("o2", "False", false))));
        pool.put(t1, q(t1, "THEORY", 15, null));
        pool.put(t2, q(t2, "THEORY", 15, null));
        List<PaperItem> items = List.of(new PaperItem(a, 1, "A", List.of("o2", "o1")), new PaperItem(b, 2, "A", List.of("o3", "o1", "o2")),
                new PaperItem(c, 3, "A", List.of("o1", "o2")), new PaperItem(t1, 4, "B", List.of()), new PaperItem(t2, 5, "B", List.of()));
        UUID stranger = UUID.randomUUID();
        List<Answer> answers = SubmissionService.canonical(List.of(new Answer(a, List.of("o2"), null), new Answer(b, List.of("o1", "o3"), null),
                new Answer(c, List.of("o2"), null), new Answer(t1, List.of(), "Reverse the pointers one by one."), new Answer(t2, List.of(), "  "),
                new Answer(stranger, List.of("o1"), null)));
        SubmissionService.Marking m = SubmissionService.mark(items, pool, answers);
        assertThat(m.objective()).isEqualTo(3.0);
        assertThat(m.max()).isEqualTo(4.0);
        assertThat(m.theory()).hasSize(1);
        assertThat(m.theory().get(0).getWordCount()).isEqualTo(6);
        assertThat(m.ignored()).isEqualTo(1);
        assertThat(m.counted()).isEqualTo(4);
    }

    @Test
    void theSameAnswersInAnotherOrderHashTheSame() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        List<Answer> one = SubmissionService.canonical(List.of(new Answer(a, List.of("o3", "o1"), null), new Answer(b, null, " text ")));
        List<Answer> two = SubmissionService.canonical(List.of(new Answer(b, List.of(), "text"), new Answer(a, List.of("o1", "o3", "o1"), null)));
        assertThat(PaperDrawer.sha256(JsonText.write(one))).isEqualTo(PaperDrawer.sha256(JsonText.write(two)));
        List<Answer> three = SubmissionService.canonical(List.of(new Answer(a, List.of("o1"), null), new Answer(b, List.of(), "text")));
        assertThat(PaperDrawer.sha256(JsonText.write(three))).isNotEqualTo(PaperDrawer.sha256(JsonText.write(one)));
    }

    @Test
    void candidateCodesAreUnique() {
        Set<String> used = new HashSet<>();
        SplittableRandom r = new SplittableRandom(1);
        for (int i = 0; i < 9500; i++) Marker.candidateCode(used, r);
        assertThat(used).hasSize(9500).allSatisfy(c -> assertThat(c).startsWith("C-"));
    }
}
