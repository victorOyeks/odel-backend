package com.odel.live.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.live.config.LiveProperties;
import com.odel.live.service.Intervals;
import com.odel.live.service.Intervals.Span;
import com.odel.live.service.Labels;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Google over plain HTTPS (no client library): OAuth 2.0 with offline access, Calendar v3 (the event and its Meet link), Meet REST v2
 * (conference records, participants, their sessions, recordings) and Drive v3 (the recording file). The client id and secret come from
 * the environment only (ODEL_GOOGLE_LIVE_CLIENT_ID / _SECRET).
 */
public class GoogleMeetingProvider implements MeetingProvider {
    private static final Logger log = LoggerFactory.getLogger(GoogleMeetingProvider.class);
    static final String AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
    static final String TOKEN = "https://oauth2.googleapis.com/token";
    static final String REVOKE = "https://oauth2.googleapis.com/revoke";
    static final String USERINFO = "https://openidconnect.googleapis.com/v1/userinfo";
    static final String CALENDAR = "https://www.googleapis.com/calendar/v3/calendars/primary/events";
    static final String MEET_SPACES = "https://meet.googleapis.com/v2/spaces/";
    static final java.time.format.DateTimeFormatter RFC3339 = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    static final String MEET = "https://meet.googleapis.com/v2/";
    static final String DRIVE = "https://www.googleapis.com/drive/v3/files/";
    static final DateTimeFormatter INSTANCE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final LiveProperties.Google cfg;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    public GoogleMeetingProvider(LiveProperties.Google cfg, ObjectMapper json) {
        this.cfg = cfg;
        this.json = json;
        if (blank(cfg.clientId()) || blank(cfg.clientSecret())) {
            throw new IllegalStateException("ODEL_LIVE_MODE=google needs ODEL_GOOGLE_LIVE_CLIENT_ID and ODEL_GOOGLE_LIVE_CLIENT_SECRET");
        }
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    @Override public String mode() { return "google"; }

    // ------------------------------------------------------------------ OAuth

    @Override
    public String authorizationUrl(String state, String loginHint) {
        StringBuilder b = new StringBuilder(AUTH).append("?client_id=").append(enc(cfg.clientId()))
                .append("&redirect_uri=").append(enc(cfg.redirectUri()))
                .append("&response_type=code&scope=").append(enc(SCOPES))
                .append("&access_type=offline&prompt=consent&include_granted_scopes=true")
                .append("&state=").append(enc(state));
        if (!blank(loginHint)) b.append("&login_hint=").append(enc(loginHint));
        return b.toString();
    }

    private JsonNode form(String url, Map<String, String> fields) {
        StringBuilder body = new StringBuilder();
        fields.forEach((k, v) -> body.append(body.isEmpty() ? "" : "&").append(k).append('=').append(enc(v)));
        try {
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode j = res.body() == null || res.body().isBlank() ? json.createObjectNode() : json.readTree(res.body());
            if (res.statusCode() / 100 != 2) {
                String err = j.path("error").asText("");
                if ("invalid_grant".equals(err)) throw new ReconnectNeeded("Google no longer accepts this account's permission (" + j.path("error_description").asText(err) + ")");
                throw new ProviderException("Google answered " + res.statusCode() + " " + err);
            }
            return j;
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("Google could not be reached: " + e.getMessage());
        }
    }

    @Override
    public Tokens exchange(String code) {
        JsonNode t = form(TOKEN, Map.of("code", code, "client_id", cfg.clientId(), "client_secret", cfg.clientSecret(),
                "redirect_uri", cfg.redirectUri(), "grant_type", "authorization_code"));
        String access = t.path("access_token").asText(null);
        String email = null;
        try {
            email = call("GET", USERINFO, access, null).path("email").asText(null);
        } catch (ProviderException e) {
            log.warn("Google userinfo failed: {}", e.getMessage());
        }
        return new Tokens(t.path("refresh_token").asText(null), access, Instant.now().plusSeconds(t.path("expires_in").asLong(3600)),
                email, t.path("scope").asText(""));
    }

    @Override
    public AccessToken refresh(String refreshToken) {
        JsonNode t = form(TOKEN, Map.of("refresh_token", refreshToken, "client_id", cfg.clientId(), "client_secret", cfg.clientSecret(),
                "grant_type", "refresh_token"));
        return new AccessToken(t.path("access_token").asText(), Instant.now().plusSeconds(t.path("expires_in").asLong(3600)));
    }

    @Override
    public void revoke(String refreshToken) {
        try {
            form(REVOKE, Map.of("token", refreshToken));
        } catch (ProviderException e) {
            log.info("Google revoke: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ HTTP with a bearer token

    private JsonNode call(String method, String url, String token, Object body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + token).header("Accept", "application/json");
            if (body != null) {
                b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 404) return null;
            if (res.statusCode() / 100 != 2) {
                String msg = "";
                try {
                    JsonNode err = json.readTree(res.body()).path("error");
                    msg = err.path("message").asText("");
                    String reason = err.path("errors").path(0).path("reason").asText(err.path("status").asText(""));
                    if (!reason.isEmpty()) msg = msg + " (" + reason + ")";
                } catch (Exception ignored) { }
                String raw = res.body() == null ? "" : res.body().replaceAll("\\s+", " ");
                log.warn("Google {} {} answered {}: {}", method, url.replaceAll("\\?.*$", ""), res.statusCode(), raw.length() > 600 ? raw.substring(0, 600) : raw);
                throw new ProviderException("Google answered " + res.statusCode() + (msg.isEmpty() ? "" : ": " + msg));
            }
            return res.body() == null || res.body().isBlank() ? json.createObjectNode() : json.readTree(res.body());
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("Google could not be reached: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Calendar

    private static Map<String, String> when(Instant t) {
        // RFC 3339 with seconds: OffsetDateTime.toString() drops ":00" seconds ("10:45+01:00"), which Calendar refuses (400).
        return Map.of("dateTime", RFC3339.format(t.atZone(Labels.LAGOS)), "timeZone", "Africa/Lagos");
    }

    /**
     * The Meet room first, through the Meet REST API (so the app owns it and may set its access): asked for OPEN access (anyone
     * with the link joins without "Ask to join"); when Google refuses that (personal Gmail, a Workspace policy) the room is made with
     * Google's default access, where the host lets guests in. Then the Calendar event (one, or weekly) carries the room's link in its
     * location and description; it has no conferenceData of its own, so moving or cancelling an event never touches the room.
     */
    @Override
    public Created create(String accessToken, Meeting m) {
        JsonNode space;
        try {
            space = call("POST", MEET_SPACES.substring(0, MEET_SPACES.length() - 1), accessToken,
                    Map.of("config", Map.of("accessType", "OPEN", "entryPointAccess", "ALL")));
        } catch (ReconnectNeeded e) {
            throw e;
        } catch (ProviderException e) {
            log.info("Google refused an open Meet room ({}); making it with Google's default access", e.getMessage());
            space = call("POST", MEET_SPACES.substring(0, MEET_SPACES.length() - 1), accessToken, Map.of());
        }
        if (space == null || space.path("meetingUri").asText("").isBlank()) throw new ProviderException("Google Meet did not create the room");
        String link = space.path("meetingUri").asText();
        String code = space.path("meetingCode").asText(link.replaceAll("^.*/", ""));
        String name = space.path("name").asText(null);
        String access = space.path("config").path("accessType").asText("");
        if (access.isBlank() || access.endsWith("UNSPECIFIED")) access = "DEFAULT";
        log.info("Meet room {} ({}) created with access {}", name, code, access);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("summary", m.title());
        event.put("description", (m.description() == null ? "" : m.description() + "\n\n") + "Google Meet: " + link);
        event.put("location", link);
        event.put("start", when(m.start()));
        event.put("end", when(m.end()));
        if (m.count() > 1) event.put("recurrence", List.of(com.odel.live.service.Schedule.rrule(m.count())));
        event.put("guestsCanInviteOthers", false);
        event.put("reminders", Map.of("useDefault", false, "overrides", List.of(Map.of("method", "popup", "minutes", 10))));
        JsonNode e = call("POST", CALENDAR + "?sendUpdates=none", accessToken, event);
        if (e == null || e.path("id").asText("").isBlank()) throw new ProviderException("Google Calendar did not accept the event");
        return new Created(e.path("id").asText(), link, code, name, access);
    }

    /** "spaces/abc" filters Meet's records by the room's name; anything else is a meeting code (classes made before 29 Nov). */
    static String recordFilter(String ref) {
        return ref != null && ref.startsWith("spaces/") ? "space.name = \"" + ref + "\"" : "space.meeting_code = \"" + ref + "\"";
    }

    static String instanceId(Occurrence o) {
        return o.recurring() ? o.eventId() + "_" + INSTANCE.format(o.originalStart()) : o.eventId();
    }

    @Override
    public void update(String accessToken, Occurrence o, Instant start, Instant end, String title, String description) {
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("start", when(start));
        patch.put("end", when(end));
        if (title != null) patch.put("summary", title);
        if (description != null) patch.put("description", description);
        if (call("PATCH", CALENDAR + "/" + enc(instanceId(o)) + "?sendUpdates=none", accessToken, patch) == null) {
            throw new ProviderException("Google Calendar no longer has this class's event");
        }
    }

    @Override
    public void setCancelled(String accessToken, Occurrence o, boolean cancelled) {
        call("PATCH", CALENDAR + "/" + enc(instanceId(o)) + "?sendUpdates=none", accessToken, Map.of("status", cancelled ? "cancelled" : "confirmed"));
    }

    @Override
    public List<Busy> busy(String accessToken, Instant from, Instant to) {
        List<Busy> out = new ArrayList<>();
        String page = null;
        do {
            String url = CALENDAR + "?singleEvents=true&orderBy=startTime&maxResults=250&timeMin=" + enc(from.toString()) + "&timeMax=" + enc(to.toString())
                    + (page == null ? "" : "&pageToken=" + enc(page));
            JsonNode r = call("GET", url, accessToken, null);
            if (r == null) break;
            for (JsonNode e : r.path("items")) {
                if ("cancelled".equals(e.path("status").asText()) || "transparent".equals(e.path("transparency").asText())) continue;
                String s = e.path("start").path("dateTime").asText(null), en = e.path("end").path("dateTime").asText(null);
                if (s == null || en == null) continue;   // all-day events (holidays, out of office days) are not meetings
                String base = e.hasNonNull("recurringEventId") ? e.get("recurringEventId").asText() : e.path("id").asText();
                out.add(new Busy(java.time.OffsetDateTime.parse(s).toInstant(), java.time.OffsetDateTime.parse(en).toInstant(),
                        e.path("summary").asText("Busy"), base));
            }
            page = r.path("nextPageToken").asText(null);
        } while (page != null);
        return out;
    }

    // ------------------------------------------------------------------ Meet

    private List<String> conferenceRecords(String token, String meetingCode, Instant from, Instant to) {
        String filter = recordFilter(meetingCode) + " AND start_time >= \"" + from + "\" AND start_time <= \"" + to + "\"";
        JsonNode r = call("GET", MEET + "conferenceRecords?pageSize=10&filter=" + enc(filter), token, null);
        List<String> names = new ArrayList<>();
        if (r != null) for (JsonNode c : r.path("conferenceRecords")) names.add(c.path("name").asText());
        return names;
    }

    private List<JsonNode> pages(String url, String token, String field) {
        List<JsonNode> out = new ArrayList<>();
        String page = null;
        do {
            JsonNode r = call("GET", url + (url.contains("?") ? "&" : "?") + "pageSize=250" + (page == null ? "" : "&pageToken=" + enc(page)), token, null);
            if (r == null) break;
            r.path(field).forEach(out::add);
            page = r.path("nextPageToken").asText(null);
        } while (page != null);
        return out;
    }

    @Override
    public List<Attendee> participants(String accessToken, String meetingCode, Instant from, Instant to) {
        List<String> records = conferenceRecords(accessToken, meetingCode, from, to);
        if (records.isEmpty()) return null;
        // The lecturer joins Meet under her Google profile name ("Victor"), not her staff name: her Google user id marks her as the host.
        String hostUser = null;
        try {
            String sub = call("GET", USERINFO, accessToken, null).path("sub").asText(null);
            if (sub != null && !sub.isBlank()) hostUser = "users/" + sub;
        } catch (RuntimeException e) {
            log.info("Google userinfo not read for the host: {}", e.getMessage());
        }
        Map<String, Attendee> byName = new LinkedHashMap<>();
        for (String rec : records) {
            for (JsonNode p : pages(MEET + rec + "/participants", accessToken, "participants")) {
                String name = p.path("signedinUser").path("displayName").asText(
                        p.path("anonymousUser").path("displayName").asText(p.path("phoneUser").path("displayName").asText("Unknown")));
                List<Span> spans = new ArrayList<>();
                for (JsonNode s : pages(MEET + p.path("name").asText() + "/participantSessions", accessToken, "participantSessions")) {
                    Instant a = s.hasNonNull("startTime") ? Instant.parse(s.get("startTime").asText()) : null;
                    Instant b = s.hasNonNull("endTime") ? Instant.parse(s.get("endTime").asText()) : to;
                    if (a != null && b != null && b.isAfter(a)) spans.add(Intervals.of(a, b));
                }
                String key = p.path("signedinUser").path("user").asText(name);
                Attendee prev = byName.get(key);
                if (prev != null) { List<Span> all = new ArrayList<>(prev.spans()); all.addAll(spans); spans = all; }
                byName.put(key, new Attendee(name, null, spans, (prev != null && prev.host()) || (hostUser != null && hostUser.equals(p.path("signedinUser").path("user").asText(null)))));
            }
        }
        log.info("Meet participants: {} (host {})", byName.size(), byName.values().stream().filter(Attendee::host).count());
        return new ArrayList<>(byName.values());
    }

    @Override
    public RecordingFile recording(String accessToken, String meetingCode, Instant from, Instant to) {
        for (String rec : conferenceRecords(accessToken, meetingCode, from, to)) {
            for (JsonNode r : pages(MEET + rec + "/recordings", accessToken, "recordings")) {
                if (!"FILE_GENERATED".equals(r.path("state").asText())) continue;
                String fileId = r.path("driveDestination").path("file").asText(null);
                if (fileId == null) continue;
                JsonNode meta = call("GET", DRIVE + enc(fileId) + "?fields=id,name,size,mimeType&supportsAllDrives=true", accessToken, null);
                Long size = meta == null || !meta.hasNonNull("size") ? null : meta.get("size").asLong();
                return new RecordingFile(fileId, meta == null ? null : meta.path("name").asText(null), size, meta == null ? "video/mp4" : meta.path("mimeType").asText("video/mp4"));
            }
        }
        return null;
    }

    @Override
    public void download(String accessToken, RecordingFile f, Sink sink) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(DRIVE + enc(f.fileId()) + "?alt=media&supportsAllDrives=true"))
                    .header("Authorization", "Bearer " + accessToken).timeout(Duration.ofHours(3)).GET().build();
            HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = res.body()) {
                if (res.statusCode() / 100 != 2) throw new ProviderException("Google Drive answered " + res.statusCode() + " for the recording");
                long length = res.headers().firstValueAsLong("Content-Length").orElse(f.size() == null ? -1 : f.size());
                sink.accept(in, length);
            }
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("The recording could not be copied from Google Drive: " + e.getMessage());
        }
    }
}
