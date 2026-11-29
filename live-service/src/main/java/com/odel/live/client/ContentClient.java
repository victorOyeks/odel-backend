package com.odel.live.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.OdelProperties;
import com.odel.common.internal.InternalClient;
import com.odel.common.security.InternalKeyFilter;
import com.odel.common.tenancy.TenantContext;
import com.odel.common.tenancy.TenantFilter;
import com.odel.live.config.LiveProperties;
import com.odel.live.dto.PeerDtos.RecordingIn;
import com.odel.live.dto.PeerDtos.RecordingView;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** content-service's internal recordings: the week's video item, the streamed upload, its state, hide/show. */
@Component
public class ContentClient {
    private final InternalClient internal;
    private final LiveProperties props;
    private final OdelProperties odel;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public ContentClient(InternalClient internal, LiveProperties props, OdelProperties odel, ObjectMapper json) {
        this.internal = internal;
        this.props = props;
        this.odel = odel;
        this.json = json;
    }

    public RecordingView create(RecordingIn in) {
        return internal.postAt(props.contentUrl(), "/internal/content/recordings", in, RecordingView.class);
    }

    public RecordingView get(UUID itemId) {
        return internal.getAt(props.contentUrl(), "/internal/content/recordings/" + itemId, RecordingView.class);
    }

    public RecordingView hidden(UUID itemId, boolean hidden) {
        return internal.putAt(props.contentUrl(), "/internal/content/recordings/" + itemId + "/hidden", Map.of("hidden", hidden), RecordingView.class);
    }

    /** Streams the bytes (straight from Google Drive) into content-service, which streams them into the video host. */
    public RecordingView upload(UUID itemId, InputStream in, long length) {
        HttpRequest.BodyPublisher body = length >= 0
                ? HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(() -> in), length)
                : HttpRequest.BodyPublishers.ofInputStream(() -> in);
        HttpRequest req = HttpRequest.newBuilder(URI.create(props.contentUrl() + "/internal/content/recordings/" + itemId + "/file"))
                .header(InternalKeyFilter.HEADER, odel.internalApiKey())
                .header(TenantFilter.TENANT_ID_HEADER, TenantContext.require().toString())
                .header("Content-Type", "application/octet-stream")
                .timeout(Duration.ofHours(3)).PUT(body).build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new IllegalStateException("content-service answered " + res.statusCode() + ": " + res.body());
            return json.readValue(res.body(), RecordingView.class);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The upload was interrupted");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("content-service could not be reached: " + e.getMessage());
        }
    }
}
