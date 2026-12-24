package com.ultikits.ultitools.testkit.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.LongSupplier;

/**
 * The time the mock server started plus 50 ms for each tick since. It reads the scheduler's own tick count,
 * so a callback sees the time of the tick it runs in, whatever advanced the server.
 */
final class TickClock extends Clock {
    private static final Duration TICK = Duration.ofMillis(50);

    private final LongSupplier ticks;
    private final Instant start;
    private final ZoneId zone;

    TickClock(LongSupplier ticks, Instant start, ZoneId zone) {
        this.ticks = ticks;
        this.start = start;
        this.zone = zone;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId other) {
        return new TickClock(ticks, start, other);
    }

    @Override
    public Instant instant() {
        return start.plus(TICK.multipliedBy(ticks.getAsLong()));
    }
}
