package com.odel.content.controller.internal;

import com.odel.content.config.ContentProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;

/** The provider console's platform health (tenant-service, B10 SA-06): is Bunny Stream reachable. */
@RestController
public class VideoHealthController {
    public record Health(String mode, Boolean reachable, String message) {}

    private final ContentProperties props;
    private final RestClient http;

    public VideoHealthController(ContentProperties props) {
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @GetMapping("/internal/content/health/video")
    public Health health() {
        if (!"bunny".equalsIgnoreCase(props.videoMode())) {
            return new Health(props.videoMode(), true, "Videos use the stand-in (nothing is sent to Bunny).");
        }
        boolean reachable = bunnyAnswers();
        String message = reachable ? null : "Bunny Stream did not answer within 3 seconds.";
        return new Health(props.videoMode(), reachable, message);
    }

    /** Any answer from Bunny's API (even "unauthorised") means it is reachable. */
    private boolean bunnyAnswers() {
        try {
            http.get().uri(props.bunny().apiBase()).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
