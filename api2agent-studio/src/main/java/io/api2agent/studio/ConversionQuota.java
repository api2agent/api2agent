package io.api2agent.studio;

import java.time.Duration;
import java.util.function.LongSupplier;

final class ConversionQuota {
    private static final int CAPACITY = 20;
    private static final long REFILL = Duration.ofMillis(500).toNanos();
    private final LongSupplier clock;
    private long lastRefill;
    private long tokens = CAPACITY;

    ConversionQuota() {
        this(System::nanoTime);
    }

    ConversionQuota(LongSupplier clock) {
        this.clock = clock;
        lastRefill = clock.getAsLong();
    }

    synchronized boolean tryAcquire() {
        long now = clock.getAsLong();
        long replenished = (now - lastRefill) / REFILL;
        if (replenished > 0) {
            tokens = Math.min(CAPACITY, tokens + replenished);
            lastRefill += replenished * REFILL;
        }
        if (tokens == 0) {
            return false;
        }
        tokens--;
        return true;
    }
}
