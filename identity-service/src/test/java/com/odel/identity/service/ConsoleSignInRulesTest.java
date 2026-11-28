package com.odel.identity.service;

import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleSignInRulesTest {
    final Instant now = Instant.parse("2026-11-28T10:00:00Z");
    final LockoutPolicy.State fresh = LockoutPolicy.current(0, null, now);

    @Test
    void theRightPasswordOnAnAccountWithOneSignsIn() {
        assertThat(ConsoleSignInRules.check(true, true, fresh, now)).isEqualTo(ConsoleSignInRules.Verdict.OK);
    }

    @Test
    void aWrongPasswordAnUnknownAddressAndAnAccountWithoutAPasswordAllGetTheSameAnswer() {
        assertThat(ConsoleSignInRules.check(true, false, fresh, now)).isEqualTo(ConsoleSignInRules.Verdict.WRONG);
        assertThat(ConsoleSignInRules.check(false, false, fresh, now)).isEqualTo(ConsoleSignInRules.Verdict.WRONG);
        // No password yet: even a "match" against the stand-in hash never signs in.
        assertThat(ConsoleSignInRules.check(false, true, fresh, now)).isEqualTo(ConsoleSignInRules.Verdict.WRONG);
        ApiException e = ConsoleSignInRules.wrongPassword(LockoutPolicy.afterWrong(fresh, now));
        assertThat(e.status().value()).isEqualTo(401);
        assertThat(e.code()).isEqualTo("wrong_password");
        assertThat(e.getMessage()).isEqualTo("The email or password is not right. 4 tries left before sign-in pauses for 15 minutes. "
                + "First time here, or forgot your password? Choose Forgot password? to set a new one.");
        assertThat(e.extra()).containsEntry("attemptsLeft", 4);
    }

    @Test
    void theLastTryIsSingular() {
        var s = fresh;
        for (int i = 0; i < 4; i++) s = LockoutPolicy.afterWrong(s, now);
        assertThat(ConsoleSignInRules.wrongPassword(s).getMessage()).contains("1 try left");
    }

    @Test
    void fiveWrongPasswordsPauseSignInForFifteenMinutesEvenWithTheRightOne() {
        var s = fresh;
        for (int i = 0; i < 5; i++) s = LockoutPolicy.afterWrong(s, now);
        assertThat(ConsoleSignInRules.check(true, true, s, now.plusSeconds(60))).isEqualTo(ConsoleSignInRules.Verdict.PAUSED);
        ApiException e = ConsoleSignInRules.paused(s, now);
        assertThat(e.status().value()).isEqualTo(423);
        assertThat(e.code()).isEqualTo("locked");
        assertThat(e.getMessage()).contains("paused for 15 minutes").contains("Forgot password?");
        assertThat(e.extra()).containsEntry("retryInSeconds", 900L).containsEntry("retryAt", "2026-11-28T10:15:00Z");
        // After the pause the count starts again.
        var after = LockoutPolicy.current(s.failed(), s.lockedUntil(), now.plusSeconds(900));
        assertThat(ConsoleSignInRules.check(true, true, after, now.plusSeconds(900))).isEqualTo(ConsoleSignInRules.Verdict.OK);
    }

    @Test
    void refusalsAfterTheRightPasswordSayWhatToDo() {
        assertThat(ConsoleSignInRules.refused("suspended").getMessage()).contains("suspended").contains("platform admin");
        assertThat(ConsoleSignInRules.refused("no_role").code()).isEqualTo("no_role");
        assertThat(ConsoleSignInRules.refused("not_linked").status().value()).isEqualTo(403);
    }

    @Test
    void emptyBoxesAreNamed() {
        assertThat(ConsoleSignInRules.missing("", "x")).containsOnlyKeys("email");
        assertThat(ConsoleSignInRules.missing("not-an-email", "x")).containsOnlyKeys("email");
        assertThat(ConsoleSignInRules.missing("Chuka.Obi@oyeksglobal.com ", "")).containsEntry("password", "Enter your password.");
        assertThat(ConsoleSignInRules.missing("chuka.obi@oyeksglobal.com", "secret1x")).isEmpty();
    }

    @Test
    void codesAreHashedPerAddressAndIgnoreSpaces() {
        assertThat(ConsoleAuthService.hash("a@x.com", "123 456")).isEqualTo(ConsoleAuthService.hash("a@x.com", "123456"));
        assertThat(ConsoleAuthService.hash("a@x.com", "123456")).isNotEqualTo(ConsoleAuthService.hash("b@x.com", "123456"));
    }
}
