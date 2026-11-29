package com.odel.live.client;

import com.odel.live.service.Intervals.Span;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

/**
 * Where meetings come from: Google (Calendar v3 for the event and its Meet link, Meet REST v2 for participants and recordings, Drive v3
 * for the recording file), or a fake for local work and tests. Every call acts for one lecturer, with her access token.
 */
public interface MeetingProvider {
    String SCOPES = "openid email profile https://www.googleapis.com/auth/calendar.events "
            + "https://www.googleapis.com/auth/meetings.space.readonly https://www.googleapis.com/auth/meetings.space.created "
            + "https://www.googleapis.com/auth/drive.meet.readonly";

    String mode();

    // ---- OAuth (once per lecturer)
    String authorizationUrl(String state, String loginHint);

    Tokens exchange(String code);

    /** A fresh access token. ReconnectNeeded when Google no longer accepts the refresh token. */
    AccessToken refresh(String refreshToken);

    void revoke(String refreshToken);

    // ---- Calendar: one event per series (weekly = a recurring event), one Meet link for all its classes
    Created create(String accessToken, Meeting m);

    /** Moves or renames one class of the event (an instance of a recurring event). */
    void update(String accessToken, Occurrence o, Instant start, Instant end, String title, String description);

    void setCancelled(String accessToken, Occurrence o, boolean cancelled);

    /** Busy timed events in her primary calendar between from and to. */
    List<Busy> busy(String accessToken, Instant from, Instant to);

    // ---- Meet: what happened in a meeting between from and to (null = Meet has nothing for it yet).
    // The meeting is the room's name ("spaces/…") or, for older classes, its meeting code.
    List<Attendee> participants(String accessToken, String meetingCode, Instant from, Instant to);

    RecordingFile recording(String accessToken, String meetingCode, Instant from, Instant to);

    /** Streams the recording's bytes to the sink (no copy on disk). */
    void download(String accessToken, RecordingFile f, Sink sink);

    interface Sink {
        void accept(InputStream in, long length) throws IOException;
    }

    record Tokens(String refreshToken, String accessToken, Instant expiresAt, String email, String scopes) {}

    record AccessToken(String token, Instant expiresAt) {}

    /** count 1 = a single class; more = weekly, that many times. */
    record Meeting(String title, String description, Instant start, Instant end, int count) {}

    /** spaceName: "spaces/…" of a room made through the Meet API; access: OPEN, TRUSTED, RESTRICTED or DEFAULT (what Google gave). */
    record Created(String eventId, String joinUrl, String meetingCode, String spaceName, String access) {}

    record Occurrence(String eventId, boolean recurring, Instant originalStart) {}

    /** baseId: the recurring event's id for an instance, else the event's own id. */
    record Busy(Instant start, Instant end, String title, String baseId) {}

    /** host: the person signed in to Meet with the Google account that holds the room (the lecturer, whatever her Google name). */
    record Attendee(String name, String email, List<Span> spans, boolean host) {}

    record RecordingFile(String fileId, String name, Long size, String mimeType) {}

    class ProviderException extends RuntimeException {
        public ProviderException(String message) { super(message); }
    }

    /** Google refused the refresh token (revoked, password changed, or an app in Testing after 7 days). */
    class ReconnectNeeded extends ProviderException {
        public ReconnectNeeded(String message) { super(message); }
    }
}
