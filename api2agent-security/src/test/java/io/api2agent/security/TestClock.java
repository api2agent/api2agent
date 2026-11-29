package io.api2agent.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

final class TestClock extends Clock {
    private Instant time;

    TestClock(Instant time) {
        this.time = time;
    }

    void advance(Duration duration) {
        time = time.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(time, zone);
    }

    @Override
    public Instant instant() {
        return time;
    }
}
