package com.odel.identity.service;

import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Map;

/**
 * The provider console's password step, as pure rules (unit-tested without Redis or a database). The answer to a wrong
 * password is the same whether the address is a platform account, an account with no password yet or nobody at all, so the
 * page never tells who is on the platform team. Five wrong passwords pause sign-in for 15 minutes ({@link LockoutPolicy}).
 */
public final class ConsoleSignInRules {
    private ConsoleSignInRules() {}

    public enum Verdict { OK, WRONG, PAUSED }

    /**
     * What to do with a typed password. accountHasPassword is false for an unknown address and for a platform account that
     * has not set its password yet; both are answered like a wrong password.
     */
    public static Verdict check(boolean accountHasPassword, boolean passwordMatches, LockoutPolicy.State state, Instant now) {
        if (state.locked(now)) return Verdict.PAUSED;
        return accountHasPassword && passwordMatches ? Verdict.OK : Verdict.WRONG;
    }

    public static ApiException wrongPassword(LockoutPolicy.State after) {
        int left = after.attemptsLeft();
        String tries = left == 1 ? "1 try" : left + " tries";
        return new ApiException(HttpStatus.UNAUTHORIZED, "wrong_password",
                "The email or password is not right. " + tries + " left before sign-in pauses for 15 minutes. "
                        + "First time here, or forgot your password? Choose Forgot password? to set a new one.",
                null, Map.of("attemptsLeft", left));
    }

    public static ApiException paused(LockoutPolicy.State s, Instant now) {
        return new ApiException(HttpStatus.LOCKED, "locked",
                "Too many wrong passwords. Sign-in is paused for 15 minutes. You can set a new password now with Forgot password? instead.",
                null, Map.of("retryAt", s.lockedUntil().toString(), "retryInSeconds", s.retryInSeconds(now)));
    }

    /** Why a platform account that typed the right password (or proved its mailbox) still may not sign in. */
    public static ApiException refused(String reason) {
        return switch (reason) {
            case "suspended" -> new ApiException(HttpStatus.FORBIDDEN, "suspended",
                    "Your platform account is suspended. Ask a platform admin if you think this is a mistake.");
            case "no_role" -> new ApiException(HttpStatus.FORBIDDEN, "no_role",
                    "Your platform account has no role yet. Ask a platform admin to give you one, then sign in again.");
            default -> new ApiException(HttpStatus.FORBIDDEN, "not_linked",
                    "This email is not on the platform team. Ask a platform admin to add you, then try again.");
        };
    }

    /** Field errors for the email and password boxes before anything is checked (empty when both are filled in). */
    public static Map<String, String> missing(String email, String password) {
        if (!StaffEmailRules.looksLikeEmail(StaffEmailRules.normalise(email))) return Map.of("email", "Enter your work email, for example name@oyeksglobal.com.");
        if (password == null || password.isEmpty()) return Map.of("password", "Enter your password.");
        return Map.of();
    }
}
