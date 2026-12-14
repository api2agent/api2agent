package io.api2agent.studio;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversionQuotaTest {
    @Test
    void refillsGraduallyAndCapsTheInitialBurst() {
        var time = new AtomicLong();
        var quota = new ConversionQuota(time::get);
        exhaustBurst(quota);
        time.addAndGet(Duration.ofMillis(499).toNanos());
        assertFalse(quota.tryAcquire());
        time.addAndGet(Duration.ofMillis(1).toNanos());
        assertTrue(quota.tryAcquire());
        assertFalse(quota.tryAcquire());
        time.addAndGet(Duration.ofMinutes(1).toNanos());
        exhaustBurst(quota);
    }

    private static void exhaustBurst(ConversionQuota quota) {
        for (int i = 0; i < 20; i++) assertTrue(quota.tryAcquire());
        assertFalse(quota.tryAcquire());
    }
}
