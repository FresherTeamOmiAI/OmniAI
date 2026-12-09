package com.omniai.channel;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * {@link IdempotencyStore} trong bộ nhớ (LRU, có hạn theo ttl). Chỉ đúng khi chạy một instance và mất khi restart.
 * Dùng cho test, cho {@code omniai.idempotency.store=memory}, và làm chỗ dựa khi Redis không trả lời
 * ({@link RedisIdempotencyStore}).
 */
public class MemoryIdempotencyStore implements IdempotencyStore {

    private static final String PENDING = "";

    private record Entry(String value, Instant expiresAt) {
    }

    private final Clock clock;
    private final Map<String, Entry> entries;

    public MemoryIdempotencyStore() {
        this(10_000, Clock.systemUTC());
    }

    public MemoryIdempotencyStore(int capacity, Clock clock) {
        this.clock = clock;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > capacity;
            }
        };
    }

    @Override
    public synchronized boolean claim(String key, Duration ttl) {
        Entry current = live(key);
        if (current != null) {
            return false;
        }
        entries.put(key, new Entry(PENDING, clock.instant().plus(ttl)));
        return true;
    }

    @Override
    public synchronized void release(String key) {
        entries.remove(key);
    }

    @Override
    public synchronized void complete(String key, String value, Duration ttl) {
        entries.put(key, new Entry(value, clock.instant().plus(ttl)));
    }

    @Override
    public synchronized Optional<String> result(String key) {
        Entry current = live(key);
        return current == null || PENDING.equals(current.value()) ? Optional.empty() : Optional.of(current.value());
    }

    private Entry live(String key) {
        Entry current = entries.get(key);
        if (current != null && !current.expiresAt().isAfter(clock.instant())) {
            entries.remove(key);
            return null;
        }
        return current;
    }
}
