package com.odel.cbt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.cbt.client.FakeExams;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class SeatLabelsTest {
    @Test
    void roomLettersAndSeatNumbers() {
        assertThat(SeatLabels.letter(0)).isEqualTo("A");
        assertThat(SeatLabels.letter(2)).isEqualTo("C");
        assertThat(SeatLabels.letter(26)).isEqualTo("AA");
        assertThat(SeatLabels.all("A", 3)).containsExactly("A-01", "A-02", "A-03");
        assertThat(SeatLabels.working("A", 40, Set.of("A-27"))).hasSize(39).doesNotContain("A-27").contains("A-40");
        assertThat(SeatLabels.normalise("a-7")).isEqualTo("A-07");
        assertThat(SeatLabels.normalise("A14")).isEqualTo("A-14");
        assertThat(SeatLabels.normalise("14")).isNull();
    }

    @Test
    void aDifferentPaperPerStudentTheSameEveryTimeAndQuestionIdsAtAnyDepth() {
        FakeExams fake = new FakeExams(new ObjectMapper());
        UUID exam = UUID.randomUUID();
        fake.add(new FakeExams.Spec(exam, UUID.randomUUID(), UUID.randomUUID(), "CSC 201", "Data Structures", UUID.randomUUID(), "CBT", 90, 40, 2, "Exam"));
        UUID adeola = UUID.randomUUID(), emeka = UUID.randomUUID();
        var p1 = fake.paper(exam, adeola, UUID.randomUUID());
        var p2 = fake.paper(exam, emeka, UUID.randomUUID());
        assertThat(p1.checksum()).isNotEqualTo(p2.checksum());
        assertThat(fake.paper(exam, adeola, UUID.randomUUID()).checksum()).isEqualTo(p1.checksum());
        List<String> ids = HallService.questionIds(p1.paper());
        assertThat(ids).hasSize(42).doesNotHaveDuplicates().contains("q-o-1", "q-o-40", "q-t-1", "q-t-2");
        assertThat(HallService.questionIds(p2.paper())).containsExactlyInAnyOrderElementsOf(ids).isNotEqualTo(ids);
        assertThat(p1.paper().toString()).doesNotContain("correct");
    }
}
