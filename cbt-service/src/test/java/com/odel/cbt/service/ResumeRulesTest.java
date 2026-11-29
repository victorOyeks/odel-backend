package com.odel.cbt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.odel.cbt.dto.CbtDtos.FlagView;
import com.odel.cbt.dto.CbtDtos.ResumeState;
import com.odel.cbt.dto.CbtDtos.StoredFlag;
import com.odel.cbt.dto.CbtDtos.SyncEvent;
import com.odel.cbt.dto.CbtDtos.StoredAnswer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class ResumeRulesTest {
    static final ObjectMapper JSON = new ObjectMapper();

    static StoredAnswer ans(String q, String json, int seq) throws Exception {
        return new StoredAnswer(q, json == null ? NullNode.getInstance() : JSON.readTree(json), seq, Instant.parse("2027-04-12T08:10:00Z"));
    }

    @Test
    void aFreshAttemptStartsAtOne() {
        ResumeState r = ResumeRules.of(0, List.of(), List.of());
        assertThat(r.lastSeq()).isZero();
        assertThat(r.ackedThrough()).isZero();
        assertThat(r.nextSeq()).isEqualTo(1);
        assertThat(r.missing()).isEmpty();
        assertThat(r.answers()).isEmpty();
    }

    @Test
    void anUnbrokenRunCarriesOnFromTheHighestSeq() throws Exception {
        ResumeState r = ResumeRules.of(10, List.of(), List.of(ans("q-o-2", "{\"optionIds\":[\"o3\"]}", 9), ans("q-o-1", "{\"optionIds\":[\"o1\"]}", 4)));
        assertThat(r.lastSeq()).isEqualTo(10);
        assertThat(r.nextSeq()).isEqualTo(11);
        assertThat(r.answers()).extracting(StoredAnswer::questionId).containsExactly("q-o-1", "q-o-2");
        assertThat(r.answers().get(1).answer().toString()).isEqualTo("{\"optionIds\":[\"o3\"]}");
    }

    @Test
    void gapsLeftByADeadComputerAreListedAndNumberingGoesPastTheHighestStored() {
        // 1..5 in a run, 8 and 9 arrived, 6 and 7 never will (that computer died)
        ResumeState r = ResumeRules.of(3, List.of(4, 5, 8, 9), List.of());
        assertThat(r.ackedThrough()).isEqualTo(5);
        assertThat(r.lastSeq()).isEqualTo(9);
        assertThat(r.nextSeq()).isEqualTo(10);
        assertThat(r.missing()).containsExactly("6-7");
    }

    @Test
    void clearedAnswersAreLeftOutAndTheoryComesBackAsSent() throws Exception {
        ResumeState r = ResumeRules.of(3, List.of(), List.of(ans("q-o-1", null, 2), ans("q-t-1", "{\"text\":\"A stack is LIFO.\"}", 3)));
        assertThat(r.answers()).hasSize(1);
        assertThat(r.answers().get(0).answer().get("text").asText()).isEqualTo("A stack is LIFO.");
        assertThat(r.answers().get(0).seq()).isEqualTo(3);
    }

    @Test
    void signingInTwiceGivesTheSame() throws Exception {
        List<StoredAnswer> a = List.of(ans("q-o-1", "{\"optionIds\":[\"o1\"]}", 1));
        assertThat(ResumeRules.of(1, List.of(3), a)).isEqualTo(ResumeRules.of(1, List.of(3), a));
    }

    @Test
    void flagsComeBackAnsweredOrNotAndUnflaggedOnesAreLeftOut() throws Exception {
        List<StoredAnswer> a = List.of(ans("q-o-1", "{\"optionIds\":[\"o1\"]}", 1), ans("q-o-2", "{\"optionIds\":[\"o2\"]}", 2));
        List<StoredFlag> f = List.of(new StoredFlag("q-o-5", true, 6), new StoredFlag("q-o-1", true, 3), new StoredFlag("q-o-2", false, 5));
        ResumeState r = ResumeRules.of(6, List.of(), a, f);
        assertThat(r.flagged()).extracting(FlagView::questionId).containsExactly("q-o-1", "q-o-5");
        assertThat(r.flagged()).extracting(FlagView::seq).containsExactly(3, 6);
        // flags never count as answers: q-o-5 is flagged but not answered
        assertThat(r.answers()).extracting(StoredAnswer::questionId).containsExactly("q-o-1", "q-o-2");
        assertThat(r.lastSeq()).isEqualTo(6);
        assertThat(r.nextSeq()).isEqualTo(7);
    }

    @Test
    void noFlagsGivesAnEmptyList() {
        assertThat(ResumeRules.of(0, List.of(), List.of()).flagged()).isEmpty();
    }

    @Test
    void aFlagEventReadsFromTheSyncAndAnAnswerEventIsNotOne() throws Exception {
        SyncEvent flag = JSON.findAndRegisterModules().readValue("{\"seq\":4,\"questionId\":\"q-o-3\",\"flag\":true,\"at\":\"2027-04-12T08:10:00Z\"}", SyncEvent.class);
        assertThat(flag.flagEvent()).isTrue();
        assertThat(flag.flag()).isTrue();
        assertThat(flag.answer()).isNull();
        SyncEvent unflag = JSON.readValue("{\"seq\":5,\"questionId\":\"q-o-3\",\"flag\":false}", SyncEvent.class);
        assertThat(unflag.flagEvent()).isTrue();
        assertThat(unflag.flag()).isFalse();
        SyncEvent answer = JSON.readValue("{\"seq\":6,\"questionId\":\"q-o-3\",\"answer\":{\"optionIds\":[\"o1\"]}}", SyncEvent.class);
        assertThat(answer.flagEvent()).isFalse();
        assertThat(answer.answer().get("optionIds").get(0).asText()).isEqualTo("o1");
    }
}
