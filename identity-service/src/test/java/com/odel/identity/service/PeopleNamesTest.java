package com.odel.identity.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PeopleNamesTest {
    @Test
    void anInvitedNameNeedsLetters() {
        assertThat(PeopleService.hasLetter("Dr Funmi Bello")).isTrue();
        assertThat(PeopleService.hasLetter("O'Neil 2")).isTrue();
        assertThat(PeopleService.hasLetter("123455")).isFalse();
        assertThat(PeopleService.hasLetter("--- 1")).isFalse();
    }
}
