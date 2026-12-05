package com.omniai.channel;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** {@link ChatRateLimiter} trong bộ nhớ: đúng cho 1 instance, test, và lúc Redis lỗi (T-24.4). */
public class MemoryChatRateLimiter implements ChatRateLimiter {

    private static final int CLEANUP_ABOVE = 50_000;

    private record Window(long bucket, long count) {
    }

    private final Map<String, Window> counters = new ConcurrentHashMap<>();
    private final Clock clock;

    public MemoryChatRateLimiter() {
        this(Clock.systemUTC());
    }

    public MemoryChatRateLimiter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public long hit(String key, Duration window) {
        long bucket = clock.millis() / window.toMillis();
        String mapKey = key + "|" + window.toSeconds();
        Window now = counters.merge(mapKey, new Window(bucket, 1),
                (old, fresh) -> old.bucket() == bucket ? new Window(bucket, old.count() + 1) : fresh);
        if (counters.size() > CLEANUP_ABOVE) {
            // Spam bằng nhiều session khác nhau: bỏ các cửa sổ đã qua để bộ nhớ không phình mãi.
            counters.entrySet().removeIf(e -> e.getValue().bucket() < bucket - 1);
        }
        return now.count();
    }
}
