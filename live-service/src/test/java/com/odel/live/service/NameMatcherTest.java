package com.odel.live.service;

import com.odel.live.service.NameMatcher.Candidate;
import com.odel.live.service.NameMatcher.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NameMatcherTest {
    final UUID adeola = UUID.randomUUID(), chidi = UUID.randomUUID(), emeka = UUID.randomUUID();
    final List<Candidate> list = List.of(new Candidate(adeola, "WU/ODL/24/0153", "Adeola Okafor"),
            new Candidate(chidi, "WU/ODL/24/0154", "Chidi Nwosu"), new Candidate(emeka, "WU/ODL/24/0219", "Emeka Obi"));

    @Test
    void theMatricsLastTwoPartsAreTheKey() {
        assertThat(NameMatcher.key("WU/ODL/24/0153")).isEqualTo("24/0153");
        assertThat(NameMatcher.key("24/0153")).isEqualTo("24/0153");
        assertThat(NameMatcher.key("ABC123")).isEqualTo("ABC123");
    }

    @Test
    void theNumberIsReadHoweverItIsWritten() {
        assertThat(NameMatcher.numberIn("Adeola Okafor 24/0153")).contains("24/0153");
        assertThat(NameMatcher.numberIn("Adeola Okafor 24-0153")).contains("24/0153");
        assertThat(NameMatcher.numberIn("Adeola Okafor 24 0153")).contains("24/0153");
        assertThat(NameMatcher.numberIn("Adeola Okafor (24/0153)")).contains("24/0153");
        assertThat(NameMatcher.numberIn("24/0153 Adeola")).contains("24/0153");
        assertThat(NameMatcher.numberIn("Adeola Okafor")).isEmpty();
        assertThat(NameMatcher.numberIn("Room 2024")).isEmpty();
    }

    @Test
    void matchedByNumberEvenWithANickname() {
        assertThat(NameMatcher.match("Adeola Okafor 24/0153", list, "Dr Funmi Bello").studentId()).isEqualTo(adeola);
        assertThat(NameMatcher.match("Ade 24/0153", list, "Dr Funmi Bello").kind()).isEqualTo(Kind.AUTO);
        assertThat(NameMatcher.match("Emeka (24-0219)", list, null).studentId()).isEqualTo(emeka);
    }

    @Test
    void noNumberOrAnUnknownOneIsANameToCheck() {
        assertThat(NameMatcher.match("Ade O.", list, "Dr Funmi Bello").kind()).isEqualTo(Kind.UNMATCHED);
        assertThat(NameMatcher.match("Adeola Okafor", list, "Dr Funmi Bello").kind()).as("a name alone is never trusted").isEqualTo(Kind.UNMATCHED);
        assertThat(NameMatcher.match("Someone 24/9999", list, null).kind()).isEqualTo(Kind.UNMATCHED);
        List<Candidate> twice = List.of(new Candidate(adeola, "WU/ODL/24/0153", "Adeola Okafor"), new Candidate(chidi, "WU/SCI/24/0153", "Chidi Nwosu"));
        assertThat(NameMatcher.match("A 24/0153", twice, null).kind()).as("two students with that number").isEqualTo(Kind.UNMATCHED);
    }

    @Test
    void theLecturerIsSetAside() {
        assertThat(NameMatcher.match("Funmi Bello", list, "Dr Funmi Bello").kind()).isEqualTo(Kind.HOST);
        assertThat(NameMatcher.match("Bello Funmi", list, "Dr Funmi Bello").kind()).isEqualTo(Kind.HOST);
        assertThat(NameMatcher.match("Funmi", list, "Dr Funmi Bello").kind()).isEqualTo(Kind.UNMATCHED);
    }

    @Test
    void suggestionsShareANameWord() {
        assertThat(NameMatcher.suggestions("Adeola's iPhone", list)).extracting(Candidate::studentId).containsExactly(adeola);
        assertThat(NameMatcher.suggestions("Adeola O", list)).extracting(Candidate::studentId).containsExactly(adeola);
        assertThat(NameMatcher.suggestions("Chidi Obi", list)).extracting(Candidate::studentId).containsExactlyInAnyOrder(chidi, emeka);
        assertThat(NameMatcher.suggestions("X", list)).isEmpty();
    }
}
