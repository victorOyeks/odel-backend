package com.odel.live.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.OdelProperties;
import com.odel.common.Tokens;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.ResolvedHost;
import com.odel.common.tenancy.TenantContext;
import com.odel.live.client.MeetingProvider;
import com.odel.live.client.MeetingProvider.ProviderException;
import com.odel.live.client.MeetingProvider.ReconnectNeeded;
import com.odel.live.client.PeerClient;
import com.odel.live.dto.LiveDtos.GoogleStatus;
import com.odel.live.dto.PeerDtos.StaffView;
import com.odel.live.dto.PeerDtos.TenantView;
import com.odel.live.entity.GoogleAccount;
import com.odel.live.repository.GoogleAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A lecturer's Google connection (LC-02b): consent with offline access on Google's page, Google's answer at the one central callback on
 * the API host, then a one-time handoff back on her university's host where her session is (like the staff sign-in). The refresh token is
 * kept sealed; access tokens are refreshed when needed; a refused refresh token marks the account "reconnect" and tells her once.
 */
@Service
public class GoogleAccountService {
    private static final Logger log = LoggerFactory.getLogger(GoogleAccountService.class);
    static final String STATE = "odel:live:google:state:";
    static final String HANDOFF = "odel:live:google:handoff:";
    static final String DEFAULT_RETURN = "/staff/live-classes";
    public static final String RECONNECT_MESSAGE = "Your Google connection has expired. Reconnect your Google account to keep creating Meet links.";
    public static final String NOT_CONNECTED_MESSAGE = "Connect your Google account to create Meet links, or paste a meeting link instead.";

    private final MeetingProvider provider;
    private final GoogleAccountRepository accounts;
    private final TokenBox box;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final OdelProperties odel;
    private final PeerClient peers;
    private final AccessService access;
    private final AuditService audit;
    private final Notifier notifier;
    private final TransactionTemplate tx;

    public GoogleAccountService(MeetingProvider provider, GoogleAccountRepository accounts, TokenBox box, StringRedisTemplate redis, ObjectMapper json,
                                OdelProperties odel, PeerClient peers, AccessService access, AuditService audit, Notifier notifier, TransactionTemplate tx) {
        this.provider = provider;
        this.accounts = accounts;
        this.box = box;
        this.redis = redis;
        this.json = json;
        this.odel = odel;
        this.peers = peers;
        this.access = access;
        this.audit = audit;
        this.notifier = notifier;
        this.tx = tx;
    }

    record State(UUID tenantId, UUID userId, String host, String returnTo) {}

    record Handoff(UUID tenantId, UUID userId, String returnTo, String sealedTokens) {}

    // ------------------------------------------------------------------ status

    public GoogleStatus status(CurrentUser cu) {
        access.requireStaff(cu);
        TenantView t = peers.tenant();
        String signIn = t.staffSignIn() == null ? "GOOGLE" : t.staffSignIn();
        String defaultMode = "GOOGLE".equals(signIn) ? "GOOGLE_MEET" : "LINK";
        Optional<GoogleAccount> a = tx.execute(s -> accounts.forUser(cu.userId()));
        String status = a.map(x -> x.getStatus().name()).orElse("NOT_CONNECTED");
        String message = switch (status) {
            case "CONNECTED" -> "Meet links are created in " + a.get().getEmail() + "'s Google Calendar.";
            case "NEEDS_RECONNECT" -> RECONNECT_MESSAGE;
            default -> "GOOGLE_MEET".equals(defaultMode) ? "Connect your Google account so we can create Meet links for your classes."
                    : "Your university does not use Google: paste a Teams, Zoom or other meeting link when you schedule, or connect a Google account.";
        };
        String email = a.map(GoogleAccount::getEmail).orElse(null);
        boolean personal = email == null || email.endsWith("@gmail.com") || email.endsWith("@googlemail.com");
        return new GoogleStatus(provider.mode(), status, email, a.map(GoogleAccount::getConnectedAt).orElse(null), message, defaultMode, signIn,
                !personal, personal ? "Meet records only on Google Workspace accounts. On a personal Gmail account, upload the recording by hand."
                        : "Press Record in Meet: the recording is posted to the course week for you.");
    }

    // ------------------------------------------------------------------ connect

    static String safeReturn(String returnTo) {
        if (returnTo == null || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\") || returnTo.length() > 300) return DEFAULT_RETURN;
        return returnTo;
    }

    static String with(String path, String query) {
        return path + (path.contains("?") ? "&" : "?") + query;
    }

    /** Where the browser goes: Google's consent page (or the dev stand-in). */
    public String connect(CurrentUser cu, ResolvedHost host, String returnTo) {
        String back = safeReturn(returnTo);
        if (!AccessService.isStaff(cu) || (cu.activeRole() != Role.LECTURER && cu.activeRole() != Role.ODEL_ADMIN)) {
            return with(back, "google=error&reason=forbidden");
        }
        String state = Tokens.random(24);
        put(STATE + state, new State(cu.tenantId(), cu.userId(), host.host(), back), Duration.ofMinutes(10));
        String hint = null;
        try {
            StaffView v = peers.user(cu.userId());
            hint = v == null ? null : v.email();
        } catch (RuntimeException ignored) { }
        return provider.authorizationUrl(state, hint);
    }

    /** Google's answer, on the API host. Null when the state is unknown or expired (the caller shows a plain page). */
    public String callback(String state, String code, String error) {
        if (state == null) return null;
        State s = take(STATE + state, State.class);
        if (s == null) return null;
        String origin = odel.webScheme() + "://" + s.host();
        if (error != null || code == null || code.isBlank()) return origin + with(s.returnTo(), "google=error&reason=cancelled");
        MeetingProvider.Tokens t;
        try {
            t = provider.exchange(code);
        } catch (ProviderException e) {
            log.warn("Google connect failed: {}", e.getMessage());
            return origin + with(s.returnTo(), "google=error&reason=expired");
        }
        if (t.refreshToken() == null || t.scopes() == null || !t.scopes().contains("calendar.events")) {
            return origin + with(s.returnTo(), "google=error&reason=missing_access");
        }
        String handoff = Tokens.random(24);
        try {
            put(HANDOFF + handoff, new Handoff(s.tenantId(), s.userId(), s.returnTo(), box.seal(json.writeValueAsString(t))), Duration.ofSeconds(60));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return origin + "/api/v1/live/google/handoff?code=" + handoff;
    }

    /** Back on her university's host: only the same signed-in person who started can finish. Returns where the browser goes. */
    public String handoff(CurrentUser cu, ResolvedHost host, String code) {
        Handoff h = code == null ? null : take(HANDOFF + code, Handoff.class);
        if (h == null || !host.known() || !h.tenantId().equals(host.tenantId()) || !h.userId().equals(cu.userId())) {
            return with(h == null ? DEFAULT_RETURN : h.returnTo(), "google=error&reason=expired");
        }
        MeetingProvider.Tokens t;
        try {
            t = json.readValue(box.open(h.sealedTokens()), MeetingProvider.Tokens.class);
        } catch (Exception e) {
            return with(h.returnTo(), "google=error&reason=expired");
        }
        tx.executeWithoutResult(s -> {
            Instant now = Instant.now();
            GoogleAccount a = accounts.forUser(cu.userId()).orElseGet(() -> {
                GoogleAccount n = new GoogleAccount();
                n.setId(UUID.randomUUID());
                n.setUserId(cu.userId());
                return n;
            });
            a.setEmail(t.email());
            a.setRefreshToken(box.seal(t.refreshToken()));
            a.setAccessToken(box.seal(t.accessToken()));
            a.setAccessExpiresAt(t.expiresAt());
            a.setScopes(t.scopes());
            a.setStatus(GoogleAccount.Status.CONNECTED);
            a.setConnectedAt(now);
            a.setLastError(null);
            a.setReconnectToldAt(null);
            a.setUpdatedAt(now);
            accounts.save(a);
            audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "LIVE_GOOGLE_CONNECTED", "LIVE", a.getId(),
                    "Google account " + t.email() + " connected for Meet links", null, null));
        });
        return with(h.returnTo(), "google=connected");
    }

    public void disconnect(CurrentUser cu) {
        access.requireStaff(cu);
        GoogleAccount a = tx.execute(s -> accounts.forUser(cu.userId()).orElse(null));
        if (a == null) return;
        try {
            provider.revoke(box.open(a.getRefreshToken()));
        } catch (RuntimeException e) {
            log.info("Google revoke failed: {}", e.getMessage());
        }
        tx.executeWithoutResult(s -> {
            accounts.findById(a.getId()).ifPresent(accounts::delete);
            audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "LIVE_GOOGLE_DISCONNECTED", "LIVE", a.getId(),
                    "Google account " + a.getEmail() + " disconnected", null, null));
        });
    }

    // ------------------------------------------------------------------ tokens for the provider calls

    public boolean connected(UUID userId) {
        return Boolean.TRUE.equals(tx.execute(s -> accounts.forUser(userId).map(a -> a.getStatus() == GoogleAccount.Status.CONNECTED).orElse(false)));
    }

    /** A valid access token for the host lecturer, or 409 google_not_connected / google_reconnect. */
    public String accessToken(UUID userId) {
        GoogleAccount a = tx.execute(s -> accounts.forUser(userId).orElse(null));
        if (a == null) throw new ApiException(HttpStatus.CONFLICT, "google_not_connected", NOT_CONNECTED_MESSAGE);
        if (a.getStatus() == GoogleAccount.Status.NEEDS_RECONNECT) throw new ApiException(HttpStatus.CONFLICT, "google_reconnect", RECONNECT_MESSAGE);
        if (a.getAccessToken() != null && a.getAccessExpiresAt() != null && a.getAccessExpiresAt().isAfter(Instant.now().plusSeconds(60))) {
            return box.open(a.getAccessToken());
        }
        try {
            MeetingProvider.AccessToken t = provider.refresh(box.open(a.getRefreshToken()));
            tx.executeWithoutResult(s -> accounts.findById(a.getId()).ifPresent(x -> {
                x.setAccessToken(box.seal(t.token()));
                x.setAccessExpiresAt(t.expiresAt());
                x.setUpdatedAt(Instant.now());
            }));
            return t.token();
        } catch (ReconnectNeeded e) {
            needsReconnect(a.getId(), e.getMessage());
            throw new ApiException(HttpStatus.CONFLICT, "google_reconnect", RECONNECT_MESSAGE);
        } catch (ProviderException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "google_unavailable", "Google is not answering just now. Try again in a few minutes.");
        }
    }

    void needsReconnect(UUID accountId, String why) {
        GoogleAccount a = tx.execute(s -> accounts.findById(accountId).map(x -> {
            x.setStatus(GoogleAccount.Status.NEEDS_RECONNECT);
            x.setLastError(why == null ? null : why.substring(0, Math.min(300, why.length())));
            x.setUpdatedAt(Instant.now());
            boolean tell = x.getReconnectToldAt() == null;
            if (tell) x.setReconnectToldAt(Instant.now());
            return tell ? x : null;
        }).orElse(null));
        if (a != null) notifier.toLecturer(a.getUserId(), "live.google_reconnect", java.util.Map.of("email", a.getEmail() == null ? "" : a.getEmail()), "/staff/live-classes");
    }

    // ------------------------------------------------------------------ redis

    private void put(String key, Object value, Duration ttl) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(value), ttl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T take(String key, Class<T> type) {
        String raw = redis.opsForValue().getAndDelete(key);
        if (raw == null) return null;
        try {
            return json.readValue(raw, type);
        } catch (Exception e) {
            return null;
        }
    }
}
