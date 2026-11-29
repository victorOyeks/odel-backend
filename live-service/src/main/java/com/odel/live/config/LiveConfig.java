package com.odel.live.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.live.client.FakeMeetingProvider;
import com.odel.live.client.GoogleMeetingProvider;
import com.odel.live.client.MeetingProvider;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** ODEL_LIVE_MODE picks the meeting provider: google (needs the ODEL_GOOGLE_LIVE_* client) or fake (the default, local and tests). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LiveProperties.class)
public class LiveConfig {
    @Bean
    MeetingProvider meetingProvider(LiveProperties props, ObjectMapper json, LiveClock clock) {
        if (props.fake()) {
            LoggerFactory.getLogger(LiveConfig.class).warn("Live classes use the FAKE Google (ODEL_LIVE_MODE=fake): no real Meet links.");
            return new FakeMeetingProvider(clock, props.fakeRecordingAfterMinutes());
        }
        return new GoogleMeetingProvider(props.google(), json);
    }

    /** Three scheduler threads: the recording copy (can take minutes) runs beside the reminders, never in front of them. */
    @Bean
    org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler taskScheduler() {
        var s = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        s.setPoolSize(3);
        s.setThreadNamePrefix("live-jobs-");
        return s;
    }
}
