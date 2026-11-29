package com.odel.cbt.config;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * cbt-service's own clock: the server's real time, moved only by the dev-only /dev/cbt/clock so an exam day can be tried without
 * waiting. The exam hall, the console and the jobs all read it; candidates' browsers keep an offset to it (serverTime on every answer).
 */
@Component
public class CbtClock {
    private final Clock real;
    private volatile Duration offset = Duration.ZERO;

    public CbtClock(Clock real) {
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
