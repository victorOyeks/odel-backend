package com.odel.live.config;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * live-service's own clock: real time, moved by the dev-only /dev/live/clock so reminders, the Join window and the jobs can be tried
 * without waiting. Other services, sessions and audit times keep the real clock (this is not the shared Clock bean).
 */
@Component
public class LiveClock {
    private final Clock real;
    private volatile Duration offset = Duration.ZERO;

    public LiveClock(Clock real) {
        this.real = real;
    }

    public Instant now() {
        return real.instant().plus(offset);
    }

    public Duration offset() {
        return offset;
    }

    public void setAt(Instant at) {
        offset = Duration.between(real.instant(), at);
    }

    public void advance(Duration d) {
        offset = offset.plus(d);
    }

    public void reset() {
        offset = Duration.ZERO;
    }
}
