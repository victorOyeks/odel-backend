package com.odel.cbt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.cbt.entity.Attempt;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What exam-service receives for marking: option ids for objective answers, text for theory, and its reason words. */
class SubmitterTest {
    final ObjectMapper json = new ObjectMapper();

    @Test
    void answersAreMappedToExamServicesShape() throws Exception {
        var a = Submitter.answer("q1", json.readTree("{\"optionIds\":[\"o3\",\"o1\"]}"), 7, null);
        assertThat(a.optionIds()).containsExactly("o3", "o1");
        assertThat(a.text()).isNull();
        var t = Submitter.answer("q2", json.readTree("{\"text\":\"A stack is LIFO.\"}"), 8, null);
        assertThat(t.optionIds()).isNull();
        assertThat(t.text()).isEqualTo("A stack is LIFO.");
        assertThat(Submitter.answer("q3", json.readTree("{\"choice\":[\"b\"]}"), 9, null).optionIds()).containsExactly("b");
    }

    @Test
    void reasons() {
        assertThat(Submitter.reason(Attempt.SubmitKind.ONLINE)).isEqualTo("SUBMITTED");
        assertThat(Submitter.reason(Attempt.SubmitKind.ENDED_BY_STAFF)).isEqualTo("ENDED_BY_INVIGILATOR");
        assertThat(Submitter.reason(Attempt.SubmitKind.INCOMPLETE_SYNC)).isEqualTo("LATE_SYNC");
    }
}
