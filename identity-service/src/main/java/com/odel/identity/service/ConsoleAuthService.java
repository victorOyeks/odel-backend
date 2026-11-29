package com.odel.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.OdelProperties;
import com.odel.common.Tokens;
import com.odel.common.audit.AuditService;
import com.odel.common.internal.InternalClient;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.SessionStore;
import com.odel.common.tenancy.TenantContext;
import com.odel.identity.dto.ConsoleAuthDtos.Changed;
import com.odel.identity.dto.ConsoleAuthDtos.CodeSent;
import com.odel.identity.dto.ConsoleAuthDtos.CodeVerified;
import com.odel.identity.entity.User;
import com.odel.identity.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The provider console's own sign-in (owner's decision, 28 Nov 2026): the platform team signs in with work email and
 * password, then the authenticator two-step exactly as before (set-up with 8 backup codes the first time, trusted browsers).
 * Google is not used on the console.
 *
 * <p>"Set your password / Forgot password" emails a 6-digit code to the work address, with the students' rules
 * ({@link CodePolicy}: 15 minutes, 3 wrong tries then a new code, 60 seconds between codes, 5 an hour) kept per address, then
 * takes a new password ({@link PasswordRules}) and goes on to the two-step. Every answer is the same whether or not the
 * address is a platform account: only a real platform account's mailbox gets a code. A platform account that already has
 * an authenticator keeps it. Setting or changing the password signs out every other session.
 *
 * <p>Five wrong passwords pause sign-in for 15 minutes ({@link LockoutPolicy}); unknown addresses are counted the same way in
 * Redis so their answers match. Everything is audited for the platform tenant.
 */
@Service
public class ConsoleAuthService {
    private static final String P = "odel:console:";
    private static final String FLOW = P + "flow:";
    private static final String FLOW_FOR = P + "flow-for:";
    private static final String CODE = P + "code:";
    private static final String SENDS = P + "sends:";
    private static final String TOKEN = P + "token:";
    private static final String STRANGER = P + "stranger-fails:";
    static final Duration FLOW_TTL = Duration.ofMinutes(30);
    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(10);
    /** Compared against when the address has no password, so a wrong answer takes as long either way. */
    private static final String DUMMY_HASH = BCRYPT.encode("odel-console-no-such-account");
    private static final String FIRST_FACTOR = "a password";

    record Flow(String email) {}

    record Verified(UUID userId, String email) {}

    record Fails(int failed, Instant lockedUntil) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final UserRepository users;
    private final SignInService signIn;
    private final SessionStore sessions;
    private final InternalClient internal;
    private final AuditService audit;
    private final OdelProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ConsoleAuthService(StringRedisTemplate redis, ObjectMapper json, UserRepository users, SignInService signIn, SessionStore sessions,
                              InternalClient internal, AuditService audit, OdelProperties props, TransactionTemplate tx, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.users = users;
        this.signIn = signIn;
        this.sessions = sessions;
        this.internal = internal;
        this.audit = audit;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- sign in

    private record Outcome(String next, ApiException error) {}

    /** Email and password. A right password opens the half-way session; the two-step follows. */
    public String signIn(String typedEmail, String password, String returnTo, HttpServletRequest request, HttpServletResponse response) {
        console();
        Map<String, String> missing = ConsoleSignInRules.missing(typedEmail, password);
        if (!missing.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", missing.values().iterator().next(), missing);
        String email = StaffEmailRules.normalise(typedEmail);
        Outcome out = tx.execute(s -> {
            Instant now = clock.instant();
            Optional<User> found = users.findByEmail(email).filter(User::isStaff);
            if (found.isEmpty()) return new Outcome(null, stranger(email, password, now));
            User user = found.get();
            LockoutPolicy.State state = LockoutPolicy.current(user.getFailedSignIns(), user.getLockedUntil(), now);
            boolean has = user.getPasswordHash() != null;
            boolean matches = BCRYPT.matches(password, has ? user.getPasswordHash() : DUMMY_HASH);
            switch (ConsoleSignInRules.check(has, matches, state, now)) {
                case PAUSED -> {
                    failed(email, user, "paused", null);
                    return new Outcome(null, ConsoleSignInRules.paused(state, now));
                }
                case WRONG -> {
                    LockoutPolicy.State next = LockoutPolicy.afterWrong(state, now);
                    user.setFailedSignIns(next.failed());
                    user.setLockedUntil(next.lockedUntil());
                    users.save(user);
                    failed(email, user, has ? "wrong_password" : "no_password_yet", next);
                    return new Outcome(null, next.locked(now) ? ConsoleSignInRules.paused(next, now) : ConsoleSignInRules.wrongPassword(next));
                }
                default -> {
                    Optional<String> refused = signIn.refusal(found);
                    if (refused.isPresent()) {
                        failed(email, user, refused.get(), null);
                        return new Outcome(null, ConsoleSignInRules.refused(refused.get()));
                    }
                    if (user.getFailedSignIns() != 0 || user.getLockedUntil() != null) {
                        user.setFailedSignIns(0);
                        user.setLockedUntil(null);
                        users.save(user);
                    }
                    return new Outcome(signIn.openStaffSession(user, TenantContext.PLATFORM_TENANT_ID, safeReturn(returnTo), FIRST_FACTOR, true,
                            request, response), null);
                }
            }
        });
        if (out.error() != null) throw out.error();
        return out.next();
    }

    /** An address that is not a platform account: counted and answered exactly like a wrong password. */
    private ApiException stranger(String email, String password, Instant now) {
        BCRYPT.matches(password, DUMMY_HASH);
        Fails f = read(STRANGER + Tokens.sha256(email), Fails.class).orElse(new Fails(0, null));
        LockoutPolicy.State state = LockoutPolicy.current(f.failed(), f.lockedUntil(), now);
        if (state.locked(now)) {
            failed(email, null, "paused", null);
            return ConsoleSignInRules.paused(state, now);
        }
        LockoutPolicy.State next = LockoutPolicy.afterWrong(state, now);
        write(STRANGER + Tokens.sha256(email), new Fails(next.failed(), next.lockedUntil()), LockoutPolicy.PAUSE.plusMinutes(5));
        failed(email, null, "not_on_platform", next);
        return next.locked(now) ? ConsoleSignInRules.paused(next, now) : ConsoleSignInRules.wrongPassword(next);
    }

    private void failed(String email, User user, String reason, LockoutPolicy.State after) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reason", reason);
        detail.put("method", "PASSWORD");
        if (after != null) detail.put("failed", after.failed());
        String who = user == null ? email : user.getFullName() + " (" + email + ")";
        audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(user, email), "SIGN_IN_FAILED", "user",
                user == null ? null : user.getId(), "Console sign-in refused for " + who + " (" + reason + ")", null, detail));
        if (after != null && after.locked(clock.instant())) {
            audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(user, email), "SIGN_IN_PAUSED", "user",
                    user == null ? null : user.getId(), "Console sign-in paused for 15 minutes for " + who + " after five wrong passwords",
                    null, Map.of("lockedUntil", after.lockedUntil().toString())));
        }
    }

    // ---------------------------------------------------------------- set your password / forgot password

    /** The work email typed on "Set your password". The same answer for every address. */
    public CodeSent startPassword(String typed) {
        console();
        String email = StaffEmailRules.normalise(typed);
        if (!StaffEmailRules.looksLikeEmail(email)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Enter your work email.",
                    Map.of("email", "Enter your work email, for example name@oyeksglobal.com."));
        }
        String flowId = flowFor(email);
        Instant now = clock.instant();
        Optional<CodePolicy.Stored> live = code(email).filter(c -> now.isBefore(c.expiresAt()) && c.wrongTries() < CodePolicy.MAX_TRIES);
        CodePolicy.SendDecision decision = decision(email, now);
        if (live.isPresent() && decision.verdict() == CodePolicy.SendVerdict.TOO_SOON) {
            return view(flowId, email, live.get(), false, decision, now); // pressed twice: the code sent a moment ago still works
        }
        refuseIfLimited(decision);
        CodePolicy.Stored stored = issue(email, now);
        return view(flowId, email, stored, true, decision(email, now), now);
    }

    /** "Send a new code". */
    public CodeSent resendPassword(String flowId) {
        console();
        Flow flow = flow(flowId);
        Instant now = clock.instant();
        refuseIfLimited(decision(flow.email(), now));
        CodePolicy.Stored stored = issue(flow.email(), now);
        return view(flowId, flow.email(), stored, true, decision(flow.email(), now), now);
    }

    /** The typed code. A right one gives the token for the new-password step. */
    public CodeVerified verifyPassword(String flowId, String typed) {
        console();
        Flow flow = flow(flowId);
        String email = flow.email();
        Instant now = clock.instant();
        Optional<CodePolicy.Stored> stored = code(email);
        CodePolicy.Check check = CodePolicy.check(stored.orElse(null), hash(email, typed), typed, now);
        switch (check.verdict()) {
            case OK -> {
                redis.delete(CODE + key(email));
                Optional<User> user = tx.execute(s -> users.findByEmail(email).filter(User::isStaff));
                Optional<String> refused = signIn.refusal(user);
                endFlow(email);
                if (refused.isPresent()) {
                    // The person proved they hold the mailbox, so saying why is safe now.
                    tx.executeWithoutResult(s -> failed(email, user.orElse(null), refused.get(), null));
                    throw ConsoleSignInRules.refused(refused.get());
                }
                String token = Tokens.random(32);
                write(TOKEN + Tokens.sha256(token), new Verified(user.get().getId(), email), FLOW_TTL);
                return new CodeVerified(token, FLOW_TTL.toSeconds());
            }
            case WRONG -> {
                CodePolicy.Stored s = stored.get();
                putCode(email, new CodePolicy.Stored(s.hash(), s.sentAt(), s.expiresAt(), s.wrongTries() + 1));
                tx.executeWithoutResult(x -> codeFailed(email, "wrong_code"));
                String tries = check.attemptsLeft() == 1 ? "1 try" : check.attemptsLeft() + " tries";
                throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_code", "That code is not right. " + tries + " left before we send a new one.",
                        null, Map.of("attemptsLeft", check.attemptsLeft()));
            }
            case USED_UP -> {
                redis.delete(CODE + key(email));
                tx.executeWithoutResult(x -> codeFailed(email, "wrong_code_three_times"));
                if (decision(email, now).allowed()) {
                    issue(email, now);
                    throw new ApiException(HttpStatus.BAD_REQUEST, "new_code_sent",
                            "That code was wrong three times, so we sent a new one to " + email + ". Use the newest email.",
                            null, Map.of("email", email, "resendInSeconds", CodePolicy.RESEND_AFTER.toSeconds(),
                                    "expiresInSeconds", CodePolicy.VALID_FOR.toSeconds(), "attemptsLeft", CodePolicy.MAX_TRIES));
                }
                throw codeExpired();
            }
            default -> throw codeExpired();
        }
    }

    /**
     * The new password: saved, the pause cleared, every other session ended, then on to the two-step (always asked here, even
     * on a trusted browser). An existing authenticator is kept; an account without one sets it up next.
     */
    public String completePassword(String token, String password, String confirm, String returnTo, HttpServletRequest request,
                                   HttpServletResponse response) {
        console();
        Verified v = (token == null || token.isBlank() ? Optional.<Verified>empty() : read(TOKEN + Tokens.sha256(token), Verified.class))
                .orElseThrow(ConsoleAuthService::expired);
        Map<String, String> problems = PasswordRules.check(password, confirm);
        if (!problems.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "weak_password", problems.values().iterator().next(), problems);
        String hashed = BCRYPT.encode(password);
        record Done(String next, User user, boolean first, ApiException error) {}
        Done done = tx.execute(s -> {
            Optional<User> found = users.findInTenant(v.userId()).filter(User::isStaff);
            Optional<String> refused = signIn.refusal(found);
            if (refused.isPresent()) return new Done(null, null, false, ConsoleSignInRules.refused(refused.get()));
            User user = found.get();
            boolean first = user.getPasswordHash() == null;
            Instant now = clock.instant();
            user.setPasswordHash(hashed);
            user.setPasswordChangedAt(now);
            user.setFailedSignIns(0);
            user.setLockedUntil(null);
            user.setUpdatedAt(now);
            users.save(user);
            sessions.deleteAllForUser(user.getId());
            audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(user, v.email()), first ? "PASSWORD_SET" : "PASSWORD_RESET", "user",
                    user.getId(), user.getFullName() + (first ? " set a console password" : " reset the console password")
                    + " with a code emailed to " + CodePolicy.mask(v.email()) + "; other sessions ended", null, null));
            return new Done(signIn.openStaffSession(user, TenantContext.PLATFORM_TENANT_ID, safeReturn(returnTo), FIRST_FACTOR, false, request, response),
                    user, first, null);
        });
        if (done.error() != null) throw done.error();
        redis.delete(TOKEN + Tokens.sha256(token));
        notice(done.user(), done.first() ? "set" : "reset");
        return done.next();
    }

    // ---------------------------------------------------------------- change (signed in)

    /** Settings › Your password: the current one, then a new one. Every other session of the person ends. */
    public Changed changePassword(CurrentUser cu, String current, String next, String confirm) {
        if (cu == null || !TenantContext.PLATFORM_TENANT_ID.equals(cu.tenantId()) || cu.activeRole() == null || !cu.activeRole().isPlatformRole()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Only the platform team changes a console password here.");
        }
        Map<String, String> problems = new LinkedHashMap<>();
        PasswordRules.check(next, confirm).forEach((k, v) -> problems.put(k.equals("password") ? "newPassword" : k, v));
        if (current == null || current.isEmpty()) problems.put("currentPassword", "Enter your current password.");
        if (!problems.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "weak_password", problems.values().iterator().next(), problems);
        String hashed = BCRYPT.encode(next);
        record Result(Changed changed, User user, ApiException error) {}
        Result r = tx.execute(s -> {
            User u = users.findInTenant(cu.userId()).orElseThrow(ApiException::notFound);
            Instant now = clock.instant();
            LockoutPolicy.State state = LockoutPolicy.current(u.getFailedSignIns(), u.getLockedUntil(), now);
            if (state.locked(now)) return new Result(null, null, ConsoleSignInRules.paused(state, now));
            if (u.getPasswordHash() == null || !BCRYPT.matches(current, u.getPasswordHash())) {
                LockoutPolicy.State after = LockoutPolicy.afterWrong(state, now);
                u.setFailedSignIns(after.failed());
                u.setLockedUntil(after.lockedUntil());
                users.save(u);
                failed(u.getEmail(), u, "wrong_current_password", after);
                if (after.locked(now)) return new Result(null, null, ConsoleSignInRules.paused(after, now));
                String tries = after.attemptsLeft() == 1 ? "1 try" : after.attemptsLeft() + " tries";
                String msg = "That is not your current password. " + tries + " left before sign-in pauses for 15 minutes.";
                return new Result(null, null, new ApiException(HttpStatus.UNAUTHORIZED, "wrong_password", msg, Map.of("currentPassword", msg),
                        Map.of("attemptsLeft", after.attemptsLeft())));
            }
            if (BCRYPT.matches(next, u.getPasswordHash())) {
                return new Result(null, null, ApiException.fields(HttpStatus.BAD_REQUEST, "same_password", "Your new password must be different from the current one.",
                        Map.of("newPassword", "Your new password must be different from the current one.")));
            }
            u.setPasswordHash(hashed);
            u.setPasswordChangedAt(now);
            u.setFailedSignIns(0);
            u.setLockedUntil(null);
            u.setUpdatedAt(now);
            users.save(u);
            int ended = sessions.deleteAllForUserExcept(u.getId(), cu.sessionKey());
            audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(u, u.getEmail()), "PASSWORD_CHANGED", "user", u.getId(),
                    u.getFullName() + " changed the console password" + (ended > 0 ? "; " + ended + " other session(s) ended" : ""), null,
                    Map.of("otherSessionsEnded", ended)));
            return new Result(new Changed(ended), u, null);
        });
        if (r.error() != null) throw r.error();
        notice(r.user(), "changed");
        return r.changed();
    }

    // ---------------------------------------------------------------- invitation

    /** The link in a new platform team member's invitation: "Set your password" with the address filled in. */
    public String setPasswordLink(String email) {
        return consoleUrl() + "/sign-in/password?invited=1&email=" + URLEncoder.encode(email, StandardCharsets.UTF_8);
    }

    public String consoleUrl() {
        String host = props.consoleHost();
        if ("localhost".equals(props.baseDomain()) && !host.contains(":")) host = host + ":3000";
        return props.webScheme() + "://" + host;
    }

    // ---------------------------------------------------------------- sending

    /** Stored and counted the same way whoever the address belongs to; only a platform account that may sign in is emailed. */
    private CodePolicy.Stored issue(String email, Instant now) {
        String code = String.format("%06d", Tokens.secureRandom().nextInt(1_000_000));
        CodePolicy.Stored stored = new CodePolicy.Stored(hash(email, code), now, now.plus(CodePolicy.VALID_FOR), 0);
        putCode(email, stored);
        recordSend(email, now);
        record Who(User user, Optional<String> refused) {}
        Who who = tx.execute(s -> {
            Optional<User> u = users.findByEmail(email).filter(User::isStaff);
            return new Who(u.orElse(null), signIn.refusal(u));
        });
        if (who.refused().isEmpty()) {
            boolean first = who.user().getPasswordHash() == null;
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("fullName", who.user().getFullName());
            vars.put("code", code);
            vars.put("minutes", CodePolicy.VALID_FOR.toMinutes());
            vars.put("action", first ? "set your password" : "set a new password");
            vars.put("signInUrl", consoleUrl() + "/sign-in");
            send(who.user().getEmail(), who.user().getId(), "console.password_code", vars);
            tx.executeWithoutResult(s -> audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(who.user(), email),
                    "PASSWORD_CODE_SENT", "user", who.user().getId(), (first ? "Set-password" : "Password reset") + " code emailed to "
                    + who.user().getFullName() + " (" + CodePolicy.mask(email) + ")", null, null)));
        } else {
            String reason = who.refused().get();
            tx.executeWithoutResult(s -> audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(who.user(), email),
                    "PASSWORD_CODE_REFUSED", "user", who.user() == null ? null : who.user().getId(),
                    "Console password code asked for " + email + " (" + reason + "); nothing was emailed", null, Map.of("reason", reason))));
        }
        return stored;
    }

    private void codeFailed(String email, String reason) {
        User user = users.findByEmail(email).filter(User::isStaff).orElse(null);
        audit.record(new AuditService.Entry(TenantContext.PLATFORM_TENANT_ID, actor(user, email), "PASSWORD_CODE_FAILED", "user",
                user == null ? null : user.getId(), "Wrong console password code for " + email + " (" + reason + ")", null, Map.of("reason", reason)));
    }

    /** "Your console password was set / reset / changed": tells the owner of the mailbox straight away. */
    private void notice(User user, String what) {
        if (user == null || user.getEmail() == null) return;
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("fullName", user.getFullName());
        vars.put("what", what);
        vars.put("when", ProfileFormat.when(clock.instant()));
        vars.put("signInUrl", consoleUrl() + "/sign-in");
        send(user.getEmail(), user.getId(), "console.password_changed", vars);
    }

    private void send(String email, UUID userId, String template, Map<String, Object> vars) {
        Map<String, Object> look = new HashMap<>();
        look.put("name", "ODeL");
        look.put("shortName", "ODeL");
        look.put("primaryColor", "#1A2368");
        Map<String, Object> msg = new HashMap<>();
        msg.put("userId", userId);
        msg.put("email", email);
        msg.put("templateKey", template);
        msg.put("vars", vars);
        msg.put("tenant", look);
        internal.post(InternalClient.Service.NOTIFICATION, "/internal/messages", msg, Map.class);
    }

    // ---------------------------------------------------------------- rules and views

    private static void console() {
        if (!TenantContext.PLATFORM_TENANT_ID.equals(TenantContext.current())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "unknown_host", "This sign-in is only on the provider console.");
        }
    }

    private static String safeReturn(String returnTo) {
        if (returnTo == null || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\")) return "/";
        return returnTo;
    }

    private static AuditService.Actor actor(User user, String email) {
        return user == null ? new AuditService.Actor(null, null, email, null)
                : new AuditService.Actor(user.getId(), user.getTenantId(), user.getFullName(), null);
    }

    private CodePolicy.SendDecision decision(String email, Instant now) {
        return CodePolicy.canSend(sends(email, now), code(email).map(CodePolicy.Stored::sentAt).orElse(null), now);
    }

    private static void refuseIfLimited(CodePolicy.SendDecision d) {
        if (d.verdict() == CodePolicy.SendVerdict.HOURLY_LIMIT) {
            long minutes = Math.max(1, (d.retryInSeconds() + 59) / 60);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_codes", "You have asked for 5 codes in the last hour. Try again in "
                    + minutes + (minutes == 1 ? " minute." : " minutes."), null, Map.of("retryInSeconds", d.retryInSeconds()));
        }
        if (d.verdict() == CodePolicy.SendVerdict.TOO_SOON) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "resend_too_soon",
                    "Wait " + d.retryInSeconds() + " seconds before asking for another code.", null, Map.of("retryInSeconds", d.retryInSeconds()));
        }
    }

    private static CodeSent view(String flowId, String email, CodePolicy.Stored stored, boolean sent, CodePolicy.SendDecision after, Instant now) {
        long resendIn = Math.max(0, CodePolicy.RESEND_AFTER.toSeconds() - Duration.between(stored.sentAt(), now).toSeconds());
        long expiresIn = Math.max(0, Duration.between(now, stored.expiresAt()).toSeconds());
        return new CodeSent(flowId, email, sent, expiresIn, resendIn, Math.max(0, after.sendsLeftAfter() + (after.allowed() ? 1 : 0)));
    }

    private static ApiException codeExpired() {
        return new ApiException(HttpStatus.GONE, "code_expired", "That code has expired. Send a new one.");
    }

    private static ApiException expired() {
        return new ApiException(HttpStatus.GONE, "expired", "This took too long. Enter your work email again.");
    }

    // ---------------------------------------------------------------- Redis

    static String hash(String email, String code) {
        return Tokens.sha256("console:" + email + ":" + (code == null ? "" : code.replaceAll("\\s", "")));
    }

    private static String key(String email) {
        return Tokens.sha256(email);
    }

    private String flowFor(String email) {
        String k = FLOW_FOR + key(email);
        String existing = redis.opsForValue().get(k);
        if (existing != null && Boolean.TRUE.equals(redis.hasKey(FLOW + existing))) {
            redis.expire(FLOW + existing, FLOW_TTL);
            redis.expire(k, FLOW_TTL);
            return existing;
        }
        String id = Tokens.random(24);
        write(FLOW + id, new Flow(email), FLOW_TTL);
        redis.opsForValue().set(k, id, FLOW_TTL);
        return id;
    }

    private Flow flow(String flowId) {
        if (flowId == null || flowId.isBlank()) throw expired();
        return read(FLOW + flowId, Flow.class).orElseThrow(ConsoleAuthService::expired);
    }

    private void endFlow(String email) {
        String id = redis.opsForValue().getAndDelete(FLOW_FOR + key(email));
        if (id != null) redis.delete(FLOW + id);
    }

    private Optional<CodePolicy.Stored> code(String email) {
        return read(CODE + key(email), CodePolicy.Stored.class);
    }

    private void putCode(String email, CodePolicy.Stored stored) {
        Duration ttl = Duration.between(clock.instant(), stored.expiresAt()).plusMinutes(1);
        write(CODE + key(email), stored, ttl.isNegative() || ttl.isZero() ? Duration.ofMinutes(1) : ttl);
    }

    private List<Instant> sends(String email, Instant now) {
        String k = SENDS + key(email);
        redis.opsForZSet().removeRangeByScore(k, 0, now.minus(CodePolicy.WINDOW).toEpochMilli());
        Set<String> all = redis.opsForZSet().range(k, 0, -1);
        return all == null ? List.of() : all.stream().map(s -> Instant.ofEpochMilli(Long.parseLong(s.split(":")[0]))).toList();
    }

    private void recordSend(String email, Instant now) {
        String k = SENDS + key(email);
        redis.opsForZSet().add(k, now.toEpochMilli() + ":" + Tokens.random(4), now.toEpochMilli());
        redis.expire(k, CodePolicy.WINDOW.plusMinutes(5));
    }

    private void write(String key, Object value, Duration ttl) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(value), ttl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> Optional<T> read(String key, Class<T> type) {
        String raw = redis.opsForValue().get(key);
        if (raw == null) return Optional.empty();
        try {
            return Optional.of(json.readValue(raw, type));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
