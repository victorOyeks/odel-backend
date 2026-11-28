package com.odel.identity.dto;

/** Provider console sign-in: email and password, and "Set your password / Forgot password" by emailed code (/api/v1/auth/console). */
public final class ConsoleAuthDtos {
    private ConsoleAuthDtos() {}

    public record SignInRequest(String email, String password, String returnTo) {}

    public record StartRequest(String email) {}

    public record FlowRequest(String flowId) {}

    public record VerifyRequest(String flowId, String code) {}

    public record CompleteRequest(String token, String password, String confirmPassword, String returnTo) {}

    /**
     * The same body whether or not the address is a platform account. email: as typed (lower case); codeSent: false when a
     * code sent less than a minute ago still works.
     */
    public record CodeSent(String flowId, String email, boolean codeSent, long expiresInSeconds, long resendInSeconds, int sendsLeftThisHour) {}

    /** A right code: carries the person to the new-password step (valid 30 minutes, used once). */
    public record CodeVerified(String token, long expiresInSeconds) {}

    /** Where the browser goes next: /auth/continue?next=… (the two-step). */
    public record Next(String next) {}

    public record ChangeRequest(String currentPassword, String newPassword, String confirmPassword) {}

    /** otherSessionsEnded: how many other browsers were signed out. */
    public record Changed(int otherSessionsEnded) {}
}
