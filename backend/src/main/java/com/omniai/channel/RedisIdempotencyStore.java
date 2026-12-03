package com.omniai.channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@link IdempotencyStore} trên Redis (T-29.1): {@code SET key "" NX EX ttl} để nhận khoá, nên 2 instance backend
 * cùng nhận một webhook thì chỉ một bên xử lý. Kết quả ghi đè lên cùng khoá.
 * <p>
 * Redis không trả lời thì không chặn tin của khách: chuyển sang {@link MemoryIdempotencyStore} của instance này
 * (chống trùng trong một instance vẫn đúng), ghi cảnh báo, và {@code retry-after} sau mới thử Redis lại để mỗi
 * request không phải chờ timeout (decisions #66).
 */
public class RedisIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyStore.class);
    static final String PREFIX = "omniai:idem:";
    private static final String PENDING = "";

    private final StringRedisTemplate redis;
    private final MemoryIdempotencyStore fallback;
    private final Duration retryAfter;
    private final Clock clock;
    private volatile Instant downUntil = Instant.MIN;

    public RedisIdempotencyStore(StringRedisTemplate redis, Duration retryAfter, Clock clock) {
        this.redis = redis;
        this.retryAfter = retryAfter;
        this.clock = clock;
        this.fallback = new MemoryIdempotencyStore(10_000, clock);
    }

    @Override
    public boolean claim(String key, Duration ttl) {
        return call(() -> Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(PREFIX + key, PENDING, ttl)),
                () -> fallback.claim(key, ttl));
    }

    @Override
    public void release(String key) {
        fallback.release(key);
        call(() -> redis.delete(PREFIX + key), () -> false);
    }

    @Override
    public void complete(String key, String value, Duration ttl) {
        call(() -> {
            redis.opsForValue().set(PREFIX + key, value, ttl);
            return true;
        }, () -> {
            fallback.complete(key, value, ttl);
            return true;
        });
    }

    @Override
    public Optional<String> result(String key) {
        return call(() -> Optional.ofNullable(redis.opsForValue().get(PREFIX + key)).filter(v -> !PENDING.equals(v)),
                () -> fallback.result(key));
    }

    /** true khi đang dùng bộ nhớ thay Redis (để test và log). */
    public boolean degraded() {
        return clock.instant().isBefore(downUntil);
    }

    private <T> T call(Supplier<T> onRedis, Supplier<T> onFallback) {
        if (degraded()) {
            return onFallback.get();
        }
        try {
            return onRedis.get();
        } catch (RuntimeException e) {
            downUntil = clock.instant().plus(retryAfter);
            log.warn("Redis idempotency không dùng được ({}), chống trùng tạm trong bộ nhớ {} s", e.toString(),
                    retryAfter.toSeconds());
            return onFallback.get();
        }
    }
}
