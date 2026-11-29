package io.api2agent.security;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class MemorySecrets implements AutoCloseable {
    private static final int MAX_ENTRIES = 128;
    private static final Duration MAX_TTL = Duration.ofMinutes(30);
    private static final ScheduledThreadPoolExecutor EXPIRATIONS = expirations();

    private record Entry(char[] value, Instant expiresAt, ScheduledFuture<?> expiration) {
        void clear() {
            expiration.cancel(false);
            Arrays.fill(value, '\0');
        }

        @Override
        public String toString() {
            return "Local secret entry";
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private final Clock clock;
    private final int capacity;
    private boolean closed;

    public MemorySecrets() {
        this(Clock.systemUTC(), MAX_ENTRIES);
    }

    MemorySecrets(Clock clock, int capacity) {
        this.clock = Objects.requireNonNull(clock);
        if (capacity < 1 || capacity > MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid local secret capacity.");
        }
        this.capacity = capacity;
    }

    public synchronized void put(String id, char[] value, Duration ttl) {
        if (!SecretProviders.memoryId(id) || value == null || value.length == 0
                || value.length > SecretProviders.MAX_CHARACTERS || ttl == null || ttl.isZero() || ttl.isNegative()
                || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException("Invalid local secret.");
        }
        if (closed) {
            throw new IllegalStateException("Local secret session is closed.");
        }
        Instant now = clock.instant();
        entries.values().removeIf(entry -> {
            if (now.isBefore(entry.expiresAt())) {
                return false;
            }
            entry.clear();
            return true;
        });
        if (entries.size() == capacity && !entries.containsKey(id)) {
            throw new IllegalStateException("Local secret capacity reached.");
        }
        char[] stored = value.clone();
        var expiry = EXPIRATIONS.schedule(() -> expire(id, stored), ttl.toNanos(), TimeUnit.NANOSECONDS);
        Entry previous = entries.put(id, new Entry(stored, now.plus(ttl), expiry));
        if (previous != null) {
            previous.clear();
        }
    }

    public synchronized void revoke(String id) {
        Entry removed = entries.remove(id);
        if (removed != null) {
            removed.clear();
        }
    }

    synchronized String resolve(String id) throws IOException {
        Entry entry = entries.get(id);
        if (entry == null || !clock.instant().isBefore(entry.expiresAt())) {
            revoke(id);
            throw SecretProviders.unavailable();
        }
        return new String(entry.value());
    }

    @Override
    public synchronized void close() {
        closed = true;
        entries.values().forEach(Entry::clear);
        entries.clear();
    }

    private synchronized void expire(String id, char[] stored) {
        Entry entry = entries.get(id);
        if (entry != null && entry.value() == stored) {
            revoke(id);
        }
    }

    private static ScheduledThreadPoolExecutor expirations() {
        var executor = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }
}
