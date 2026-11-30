package com.odel.cbt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.cbt.dto.CbtDtos.Rejected;
import com.odel.cbt.dto.CbtDtos.SyncEvent;
import com.odel.cbt.service.RemovedComputerRules.*;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A computer removed during the exam (owner decision of 30 Nov 2026): its changes made before the removal are kept, later ones refused
 * (changes_after_removal); a later answer on her new computer wins; a replay is never counted twice; the report counts in plain words.
 * The small "server" below keeps the answers and the log the way HallService does (the answers table, removed_computer_changes).
 */
class RemovedComputerRulesTest {
    final ObjectMapper json = new ObjectMapper();
    final Instant started = Instant.parse("2027-04-12T08:00:00Z");
    final Instant removedAt = started.plus(Duration.ofMinutes(40));
    final UUID pcA = UUID.randomUUID();
    /** Seqs 1..20 reached the server from computer A before it was removed. */
    final Removal removal = new Removal(pcA, removedAt, 20);
    final Window window = new Window(Set.of("q1", "q2", "q3", "q4", "q5"), true, started, started.plus(Duration.ofMinutes(95)), false);

    /** answers per question, and what the removed computer's log holds per seq. */
    final Map<String, Stored> answers = new HashMap<>();
    final Map<String, JsonNode> values = new HashMap<>();
    final Map<Integer, String> log = new HashMap<>();
    final Set<Integer> mainBeforeRemoval = new HashSet<>();

    JsonNode pick(String o) {
        return json.createObjectNode().set("optionIds", json.createArrayNode().add(o));
    }

    SyncEvent ev(int seq, String q, String option, Instant at) {
        return new SyncEvent(seq, q, pick(option), at, null);
    }

    /** One batch from the removed computer, applied like HallService.removedSyncTx. */
    Merge send(SyncEvent... batch) {
        Map<String, Stored> now = new HashMap<>();
        for (SyncEvent e : batch) if (e.questionId() != null && answers.containsKey(e.questionId())) now.put(e.questionId(), answers.get(e.questionId()));
        Merge m = RemovedComputerRules.merge(List.of(batch), Map.copyOf(log), mainBeforeRemoval, now, Map.of(), removal, window);
        for (Logged x : m.logged()) log.putIfAbsent(x.event().seq(), x.outcome()); // on conflict do nothing
        m.answers().forEach((q, x) -> {
            answers.put(q, new Stored(removal.seqAtRemoval(), pcA, x.event().seq(), removedAt));
            values.put(q, x.event().answer());
        });
        return m;
    }

    /** A change through the normal sync (her new computer): the highest seq wins (answers.seq < excluded.seq). */
    void mainStream(int seq, String q, String option) {
        Stored cur = answers.get(q);
        if (cur == null || cur.seq() < seq) {
            answers.put(q, Stored.main(seq));
            values.put(q, pick(option));
        }
    }

    long logged(String outcome) {
        return log.values().stream().filter(outcome::equals).count();
    }

    @Test
    void aChangeMadeBeforeTheRemovalIsKept() {
        mainStream(18, "q1", "o1"); // reached the server before the removal
        Merge m = send(ev(21, "q1", "o3", removedAt.minusSeconds(30)), ev(22, "q2", "o2", removedAt.minusSeconds(5)));
        assertThat(m.acked()).containsExactly(21, 22);
        assertThat(m.rejected()).isEmpty();
        assertThat(values.get("q1")).isEqualTo(pick("o3"));
        assertThat(values.get("q2")).isEqualTo(pick("o2"));
        // they take the attempt's seq at the removal, so anything she changes on her new computer (numbered above it) replaces them
        assertThat(answers.get("q1").seq()).isEqualTo(20);
        assertThat(m.answers().get("q1").countedAt()).isEqualTo(removedAt.minusSeconds(30));
        assertThat(logged(RemovedComputerRules.KEPT)).isEqualTo(2);
    }

    @Test
    void aChangeMadeAfterTheRemovalIsRefusedAndCounted() {
        Merge m = send(ev(21, "q1", "o1", removedAt.minusSeconds(1)), ev(22, "q2", "o2", removedAt.plusSeconds(4)),
                ev(23, "q3", "o3", null), ev(24, "q4", "o4", removedAt.plus(Duration.ofDays(3))));
        assertThat(m.acked()).containsExactly(21);
        assertThat(m.rejected()).extracting(Rejected::reason).containsOnly("changes_after_removal");
        assertThat(m.rejected()).extracting(Rejected::seq).containsExactly(22, 23, 24);
        assertThat(values).containsOnlyKeys("q1");
        assertThat(m.count(RemovedComputerRules.AFTER_REMOVAL)).isEqualTo(3);
        assertThat(logged("changes_after_removal")).isEqualTo(3);
    }

    @Test
    void theClientClockIsClampedToTheAttemptWindow() {
        assertThat(RemovedComputerRules.countedAt(started.minus(Duration.ofHours(5)), started, removedAt)).isEqualTo(started);
        assertThat(RemovedComputerRules.countedAt(removedAt.minusSeconds(9), started, removedAt)).isEqualTo(removedAt.minusSeconds(9));
        // a clock hours behind is still before the removal: kept, and counted at the start of the exam, never earlier
        Merge m = send(ev(21, "q1", "o1", started.minus(Duration.ofHours(5))));
        assertThat(m.acked()).containsExactly(21);
        assertThat(m.answers().get("q1").countedAt()).isEqualTo(started);
    }

    @Test
    void aLaterAnswerOnTheNewComputerWins() {
        mainStream(12, "q1", "o1");
        // after the removal she signs in elsewhere (nextSeq 21) and answers q1 again, before computer A's changes arrive
        mainStream(21, "q1", "o4");
        mainStream(22, "q5", "o2");
        Merge m = send(ev(21, "q1", "o3", removedAt.minusSeconds(20)), ev(22, "q2", "o2", removedAt.minusSeconds(10)));
        // A's 21 and 22 are different changes from the new computer's 21 and 22: neither is lost nor mistaken for a replay
        assertThat(m.acked()).containsExactly(21, 22);
        assertThat(values.get("q1")).as("her later answer on the new computer stands").isEqualTo(pick("o4"));
        assertThat(values.get("q2")).isEqualTo(pick("o2"));
        assertThat(logged(RemovedComputerRules.LATER_ANSWER)).isEqualTo(1);
        assertThat(logged(RemovedComputerRules.KEPT)).isEqualTo(1);
        // and a change she makes on the new computer after A's arrived still replaces A's
        mainStream(23, "q2", "o5");
        assertThat(values.get("q2")).isEqualTo(pick("o5"));
    }

    @Test
    void theRemovedComputersOwnOrderDecidesBetweenItsChanges() {
        mainStream(19, "q1", "o1"); // A sent 19 before the removal, its 17 was still waiting
        Merge m = send(ev(17, "q1", "o9", removedAt.minusSeconds(200)), ev(25, "q2", "o1", removedAt.minusSeconds(3)), ev(24, "q2", "o7", removedAt.minusSeconds(4)));
        assertThat(values.get("q1")).as("19 came after 17 on that computer").isEqualTo(pick("o1"));
        assertThat(values.get("q2")).as("25 after 24, whatever order they arrive in").isEqualTo(pick("o1"));
        assertThat(m.acked()).containsExactly(17, 24, 25);
        // a later batch: 26 beats the 25 applied before
        send(ev(26, "q2", "o3", removedAt.minusSeconds(1)));
        assertThat(values.get("q2")).isEqualTo(pick("o3"));
    }

    @Test
    void aDuplicateIsNeverCountedTwice() {
        mainBeforeRemoval.add(20); // reached the server before the removal, only the reply was lost
        Merge first = send(ev(20, "q1", "o1", removedAt.minusSeconds(60)), ev(21, "q1", "o2", removedAt.minusSeconds(30)),
                ev(21, "q1", "o2", removedAt.minusSeconds(30)), ev(22, "q3", "o3", removedAt.plusSeconds(30)));
        assertThat(first.acked()).containsExactly(20, 21);
        assertThat(first.logged()).hasSize(2); // 21 kept, 22 refused; 20 was already on the server
        Merge again = send(ev(21, "q1", "o2", removedAt.minusSeconds(30)), ev(22, "q3", "o3", removedAt.plusSeconds(30)));
        assertThat(again.logged()).as("a replay is answered the same way and logs nothing").isEmpty();
        assertThat(again.acked()).containsExactly(21);
        assertThat(again.rejected()).containsExactly(new Rejected(22, "changes_after_removal"));
        assertThat(log).hasSize(2);
        assertThat(answers).hasSize(1);
    }

    @Test
    void otherRefusalsStillApply() {
        Merge m = send(ev(21, "q9", "o1", removedAt.minusSeconds(5)), new SyncEvent(null, "q1", null, removedAt, null));
        assertThat(m.rejected()).containsExactlyInAnyOrder(new Rejected(21, "not_on_paper"), new Rejected(0, "bad_seq"));
        Merge done = RemovedComputerRules.merge(List.of(ev(30, "q1", "o1", removedAt.minusSeconds(5))), Map.of(), Set.of(), Map.of(), Map.of(), removal,
                new Window(window.onPaper(), true, started, null, true));
        assertThat(done.rejected()).containsExactly(new Rejected(30, "submitted"));
    }

    @Test
    void anotherRemovedComputerRemovedLaterWins() {
        UUID pcB = UUID.randomUUID();
        // she moved to B after A was removed; B was removed too, and B's change to q1 was applied first
        Stored fromB = new Stored(25, pcB, 3, removedAt.plus(Duration.ofMinutes(10)));
        assertThat(RemovedComputerRules.wins(fromB, removal, 99)).isFalse();
        Stored fromEarlier = new Stored(10, pcB, 3, removedAt.minus(Duration.ofMinutes(10)));
        assertThat(RemovedComputerRules.wins(fromEarlier, removal, 1)).isTrue();
        assertThat(RemovedComputerRules.wins(null, removal, 1)).isTrue();
        assertThat(RemovedComputerRules.wins(Stored.main(21), removal, 99)).as("stored after the removal").isFalse();
        assertThat(RemovedComputerRules.wins(Stored.main(20), removal, 21)).isTrue();
    }

    @Test
    void theReportCountsInPlainWords() {
        Counts none = Counts.NONE;
        assertThat(RemovedComputerRules.message(none)).isEqualTo("No changes came from a removed computer.");
        assertThat(RemovedComputerRules.note(none)).isEmpty();
        Counts c = none.plus("KEPT", 7).plus("LATER_ANSWER", 2).plus("changes_after_removal", 3);
        assertThat(c).isEqualTo(new Counts(12, 9, 2, 3, 0));
        assertThat(RemovedComputerRules.message(c)).isEqualTo("12 changes were sent from a removed computer after it was removed: 9 accepted (made before the removal), "
                + "2 of them already changed again later (on the new computer), so the later answer stands; 3 refused because they were made after the removal.");
        assertThat(RemovedComputerRules.note(c)).isEqualTo("From a removed computer: 9 changes accepted (2 replaced by a later answer), 3 refused (made after removal)");
        Counts one = none.plus("changes_after_removal", 1).plus("submitted", 1);
        assertThat(RemovedComputerRules.message(one)).isEqualTo("2 changes were sent from a removed computer after it was removed: 0 accepted (made before the removal); "
                + "1 refused because it was made after the removal; 1 refused for another reason (for example after the exam was handed in).");
        assertThat(none.plus("KEPT", 1).plus(none.plus("KEPT", 2))).isEqualTo(new Counts(3, 3, 0, 0, 0));
    }

    @Test
    void scenarioCountsMatchTheLog() {
        mainStream(21, "q1", "o4"); // her new computer
        send(ev(21, "q1", "o3", removedAt.minusSeconds(20)), ev(22, "q2", "o2", removedAt.minusSeconds(10)), ev(23, "q3", "o1", removedAt.plusSeconds(2)));
        send(ev(22, "q2", "o2", removedAt.minusSeconds(10))); // a replay
        Counts c = Counts.NONE;
        Map<String, Integer> by = new HashMap<>();
        log.values().forEach(o -> by.merge(o, 1, Integer::sum));
        for (var e : by.entrySet()) c = c.plus(e.getKey(), e.getValue());
        assertThat(c).isEqualTo(new Counts(3, 2, 1, 1, 0));
        // answers count questions, not changes: q1 (her later answer) and q2
        assertThat(values).containsOnlyKeys("q1", "q2");
    }
}
