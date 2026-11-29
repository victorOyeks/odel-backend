package com.odel.academic.client;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** results-service (B6): are there scores under a session's grading rules? Until it answers (not running yet), there are none. */
@Component
public class ResultsClient {
    public record ScoresExist(boolean exist, int sheets) {}

    private final InternalClient internal;
    private final String baseUrl;

    public ResultsClient(InternalClient internal, @Value("${ODEL_RESULTS_URL:http://127.0.0.1:9312}") String baseUrl) {
        this.internal = internal;
        this.baseUrl = baseUrl;
    }

    public boolean scoresExist(UUID sessionId, UUID programmeId) {
        if (sessionId == null) return false;
        try {
            ScoresExist s = internal.getAt(baseUrl, "/internal/results/scores-exist?sessionId=" + sessionId
                    + (programmeId == null ? "" : "&programmeId=" + programmeId), ScoresExist.class);
            return s != null && s.exist();
        } catch (ApiException e) {
            return false;
        }
    }
}
