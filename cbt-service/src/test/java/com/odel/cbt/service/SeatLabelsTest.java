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
        var p1 = fake.paper(exam, adeola, 0);
        var p2 = fake.paper(exam, emeka, 0);
        assertThat(p1.get("checksum").asText()).isNotEqualTo(p2.get("checksum").asText());
        assertThat(fake.paper(exam, adeola, 0).get("checksum").asText()).isEqualTo(p1.get("checksum").asText());
        assertThat(fake.paper(exam, adeola, 1).get("checksum").asText()).as("a make-up draws again").isNotEqualTo(p1.get("checksum").asText());
        List<String> ids = HallService.questionIds(p1);
        assertThat(ids).hasSize(42).doesNotHaveDuplicates().contains("q-o-1", "q-o-40", "q-t-1", "q-t-2");
        assertThat(HallService.questionIds(p2)).containsExactlyInAnyOrderElementsOf(ids).isNotEqualTo(ids);
        assertThat(p1.toString()).doesNotContain("correct");
        // exam-service's own shape: questions[].questionId at the top, options with ids
        assertThat(HallService.questionIds(new ObjectMapper().createObjectNode().set("questions", new ObjectMapper().createArrayNode()
                .add(new ObjectMapper().createObjectNode().put("questionId", "x1").set("options", new ObjectMapper().createArrayNode()
                        .add(new ObjectMapper().createObjectNode().put("id", "o3"))))))).containsExactly("x1");
    }
}
