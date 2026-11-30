package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.LiveUpcoming;
import com.odel.academic.dto.CloseDtos.TutorialsUpcoming;
import com.odel.common.internal.InternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * What a semester's close does to teaching (B11): content-service archives its courses, live-service and centre-service count and
 * cancel the classes and tutorials planned after the close.
 */
@Component
public class TeachingClient {
    public record Archived(int archived) {}

    public record Cancelled(int cancelled) {}

    private final InternalClient internal;
    private final String contentUrl;
    private final String liveUrl;
    private final String centreUrl;

    public TeachingClient(InternalClient internal,
                          @Value("${ODEL_CONTENT_URL:http://127.0.0.1:9308}") String contentUrl,
                          @Value("${ODEL_LIVE_URL:http://127.0.0.1:9309}") String liveUrl,
                          @Value("${ODEL_CENTRE_URL:http://127.0.0.1:9313}") String centreUrl) {
        this.internal = internal;
        this.contentUrl = contentUrl;
        this.liveUrl = liveUrl;
        this.centreUrl = centreUrl;
    }

    public LiveUpcoming liveUpcoming(UUID semesterId, Instant after) {
        return internal.getAt(liveUrl, "/internal/live/semesters/" + semesterId + "/upcoming?after=" + after, LiveUpcoming.class);
    }

    public TutorialsUpcoming tutorialsUpcoming(UUID semesterId, Instant after) {
        return internal.getAt(centreUrl, "/internal/centre/semesters/" + semesterId + "/upcoming?after=" + after, TutorialsUpcoming.class);
    }

    public Archived archiveContent(UUID semesterId) {
        return internal.postAt(contentUrl, "/internal/content/semesters/" + semesterId + "/archive", Map.of(), Archived.class);
    }

    public Cancelled cancelLiveClasses(UUID semesterId, Instant after, String message, String byName) {
        Map<String, Object> body = Map.of("after", after, "message", message, "byName", byName);
        return internal.postAt(liveUrl, "/internal/live/semesters/" + semesterId + "/cancel-upcoming", body, Cancelled.class);
    }

    public Cancelled cancelTutorials(UUID semesterId, Instant after, String reason) {
        Map<String, Object> body = Map.of("after", after, "reason", reason);
        return internal.postAt(centreUrl, "/internal/centre/semesters/" + semesterId + "/cancel-upcoming", body, Cancelled.class);
    }
}
