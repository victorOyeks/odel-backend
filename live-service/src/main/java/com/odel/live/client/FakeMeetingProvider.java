package com.odel.live.client;

import com.odel.live.config.LiveClock;
import com.odel.live.service.Intervals;
import com.odel.live.service.Intervals.Span;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory stand-in for Google (ODEL_LIVE_MODE=fake, the local default): consent by a typed email, tokens that can be made to expire,
 * Meet links that open a dev page (and can be made to fail), busy calendar events, a participant report and a recording that appears a
 * set time after the class (or never), all driven by the dev-only /api/v1/dev/live endpoints.
 */
public class FakeMeetingProvider implements MeetingProvider {
    private static final Logger log = LoggerFactory.getLogger(FakeMeetingProvider.class);
    private final LiveClock clock;
    private volatile int recordingAfterMinutes;
    private final AtomicInteger failLinks = new AtomicInteger();
    private volatile boolean openAccess = true;
    private final Set<String> expired = ConcurrentHashMap.newKeySet();
    private final Map<String, List<Busy>> busy = new ConcurrentHashMap<>();            // email → events
    private final Map<String, List<Attendee>> reports = new ConcurrentHashMap<>();     // meeting code → participants
    private final Map<String, Instant> recordingAt = new ConcurrentHashMap<>();        // meeting code|start → when it appears
    private final Set<String> noRecording = ConcurrentHashMap.newKeySet();
    private final Map<String, Map<String, Boolean>> events = new ConcurrentHashMap<>(); // event id → instance → cancelled
    private final Random random = new Random();

    public FakeMeetingProvider(LiveClock clock, int recordingAfterMinutes) {
        this.clock = clock;
        this.recordingAfterMinutes = recordingAfterMinutes;
    }

    @Override public String mode() { return "fake"; }

    // ---- OAuth
    @Override
    public String authorizationUrl(String state, String loginHint) {
        return "/api/v1/dev/live/google/consent?state=" + state + (loginHint == null ? "" : "&email=" + java.net.URLEncoder.encode(loginHint, java.nio.charset.StandardCharsets.UTF_8));
    }

    /** The dev consent page's code: "fake:" + the email typed. */
    @Override
    public Tokens exchange(String code) {
        if (code == null || !code.startsWith("fake:")) throw new ProviderException("Not a code from the fake consent page");
        String email = code.substring(5).trim().toLowerCase(Locale.ROOT);
        expired.remove(email);
        // Fake access tokens are already stale, so every call refreshes and an expired account is noticed at once.
        return new Tokens("fake-refresh:" + email + ":" + UUID.randomUUID(), "fake-access:" + email, Instant.now(), email, SCOPES);
    }

    static String emailOf(String token) {
        String[] p = token.split(":");
        return p.length > 1 ? p[1] : "";
    }

    @Override
    public AccessToken refresh(String refreshToken) {
        String email = emailOf(refreshToken);
        if (expired.contains(email)) throw new ReconnectNeeded("The fake Google account " + email + " needs to reconnect");
        return new AccessToken("fake-access:" + email, Instant.now());
    }

    @Override public void revoke(String refreshToken) { }

    // ---- Calendar
    @Override
    public Created create(String accessToken, Meeting m) {
        if (failLinks.get() > 0 && failLinks.getAndDecrement() > 0) throw new ProviderException("Google did not create the Meet link (fake failure)");
        String code = letters(3) + "-" + letters(4) + "-" + letters(3);
        String id = "fake" + UUID.randomUUID().toString().replace("-", "");
        events.put(id, new ConcurrentHashMap<>());
        log.info("fake Meet {} for \"{}\" ({} classes)", code, m.title(), m.count());
        return new Created(id, "/api/v1/dev/live/meet/" + code, code, "spaces/" + code, openAccess ? "OPEN" : "TRUSTED");
    }

    private String letters(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append((char) ('a' + random.nextInt(26)));
        return b.toString();
    }

    @Override
    public void update(String accessToken, Occurrence o, Instant start, Instant end, String title, String description) {
        if (!events.containsKey(o.eventId()) && o.eventId() != null && o.eventId().startsWith("fake")) events.put(o.eventId(), new ConcurrentHashMap<>());
    }

    @Override
    public void setCancelled(String accessToken, Occurrence o, boolean cancelled) {
        events.computeIfAbsent(o.eventId(), k -> new ConcurrentHashMap<>()).put(String.valueOf(o.originalStart()), cancelled);
    }

    @Override
    public List<Busy> busy(String accessToken, Instant from, Instant to) {
        return busy.getOrDefault(emailOf(accessToken), List.of()).stream()
                .filter(b -> b.start().isBefore(to) && from.isBefore(b.end())).toList();
    }

    // ---- Meet
    @Override
    public List<Attendee> participants(String accessToken, String ref, Instant from, Instant to) {
        String meetingCode = code(ref);
        for (Map.Entry<String, List<Attendee>> e : reports.entrySet()) {
            if (e.getKey().startsWith(meetingCode + "|") && within(e.getKey(), from, to)) return e.getValue();
        }
        return null;
    }

    /** The class start in a "code|start" key lies between from and to. */
    static boolean within(String key, Instant from, Instant to) {
        Instant start = Instant.parse(key.substring(key.indexOf('|') + 1));
        return !start.isBefore(from) && !start.isAfter(to);
    }

    private String keyFor(Collection<String> keys, String meetingCode, Instant from, Instant to) {
        for (String k : keys) if (k.startsWith(meetingCode + "|") && within(k, from, to)) return k;
        return null;
    }

    @Override
    public RecordingFile recording(String accessToken, String ref, Instant from, Instant to) {
        String meetingCode = code(ref);
        if (keyFor(noRecording, meetingCode, from, to) != null) return null;
        String key = keyFor(recordingAt.keySet(), meetingCode, from, to);
        if (key == null && recordingAfterMinutes < 0) return null;
        // "to" is the class end plus the provider's margin; the default delay counts from the class end the service passes as "to".
        Instant at = key != null ? recordingAt.get(key) : to.plus(Duration.ofMinutes(recordingAfterMinutes));
        if (clock.now().isBefore(at)) return null;
        return new RecordingFile("fake-file-" + meetingCode + "-" + from.getEpochSecond(), "Recording.mp4", 262_144L, "video/mp4");
    }

    @Override
    public void download(String accessToken, RecordingFile f, Sink sink) {
        byte[] bytes = new byte[f.size() == null ? 262_144 : f.size().intValue()];
        random.nextBytes(bytes);
        try {
            sink.accept(new ByteArrayInputStream(bytes), bytes.length);
        } catch (IOException e) {
            throw new ProviderException("The fake recording could not be sent: " + e.getMessage());
        }
    }

    /** "spaces/abc-defg-hij" (a room made through the Meet API) or the code itself. */
    static String code(String ref) {
        return ref != null && ref.startsWith("spaces/") ? ref.substring(7) : ref;
    }

    // ---- what the dev endpoints drive

    /** false: the fake answers like personal Gmail, which keeps Google's default access (the host admits guests). */
    public void openAccess(boolean open) {
        openAccess = open;
    }

    public void expire(String email) {
        expired.add(email.trim().toLowerCase(Locale.ROOT));
    }

    public void failLinks(int n) {
        failLinks.set(Math.max(0, n));
    }

    public void recordingAfterMinutes(int minutes) {
        recordingAfterMinutes = minutes;
    }

    public void busy(String email, List<Busy> events) {
        busy.put(email.trim().toLowerCase(Locale.ROOT), List.copyOf(events));
    }

    public record FakeAttendee(String name, int minutes, int joinOffsetMinutes) {}

    /** The report for one class (its meeting and start): each person joins at start + offset and stays that many minutes. */
    public void report(String meetingCode, Instant classStart, List<FakeAttendee> people) {
        List<Attendee> list = new ArrayList<>();
        for (FakeAttendee p : people) {
            Instant a = classStart.plus(Duration.ofMinutes(p.joinOffsetMinutes()));
            List<Span> spans = List.of(Intervals.of(a, a.plus(Duration.ofMinutes(p.minutes()))));
            list.add(new Attendee(p.name(), null, spans, false));
        }
        reports.put(meetingCode + "|" + classStart, list);
    }

    /** afterMinutes from the class end; null = never. */
    public void recording(String meetingCode, Instant classStart, Instant classEnd, Integer afterMinutes) {
        String key = meetingCode + "|" + classStart;
        if (afterMinutes == null) {
            noRecording.add(key);
            recordingAt.remove(key);
        } else {
            noRecording.remove(key);
            recordingAt.put(key, classEnd.plus(Duration.ofMinutes(afterMinutes)));
        }
    }

    public Map<String, Object> settings() {
        return Map.of("openAccess", openAccess, "failLinks", failLinks.get(), "recordingAfterMinutes", recordingAfterMinutes, "expired", expired, "busyAccounts", busy.keySet());
    }
}
