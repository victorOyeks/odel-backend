package com.odel.identity.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** B10 provider console: the support view of any account (SA-08, SA-08b, SA-08c, SA-08d). */
public final class SupportViewDtos {
    private SupportViewDtos() {}

    public record University(UUID id, String name) {}

    /** One account found by name, email or matric number. */
    public record AccountRow(
            UUID id,
            String fullName,
            String email,
            String matricNumber,
            String kind,
            String status,
            University university) {}

    public record Accounts(List<AccountRow> items) {}

    public record StartIn(UUID userId, String reason, String ticket, Integer minutes) {}

    public record RoleView(String role, String label, String scope) {}

    public record Account(
            UUID id,
            String fullName,
            String email,
            String matricNumber,
            String kind,
            String status,
            University university,
            List<RoleView> roles,
            Instant lastSignInAt,
            boolean twoStepSetUp,
            boolean lockedNow,
            Instant consentAt,
            Instant createdAt) {}

    public record Activity(Instant at, String action, String summary) {}

    public record Banner(String text, Instant endsAt, String endsAtLabel, long minutesLeft) {}

    /** An open support view: the account (read-only) and its recent activity, with the banner the console shows on top. */
    public record View(
            UUID id,
            String status,
            String reason,
            String ticket,
            String startedBy,
            Instant startedAt,
            Instant expiresAt,
            Instant endedAt,
            Banner banner,
            Account account,
            List<Activity> activity) {}

    /** A past or open view in the list (SA-09 trail). */
    public record ViewRow(
            UUID id,
            UUID userId,
            String userName,
            University university,
            String reason,
            String ticket,
            String startedBy,
            Instant startedAt,
            Instant expiresAt,
            Instant endedAt,
            String status) {}
}
