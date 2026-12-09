package com.omniai.channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * {@link ChatRateLimiter} trên Redis (T-24.4): {@code INCR omniai:rl:<khoá>:<cửa sổ>:<bucket>}, lần đầu thì đặt hạn
 * 2 cửa sổ, nên nhiều instance backend đếm chung. Redis lỗi thì đếm tạm trong bộ nhớ của instance này và
 * {@code retryAfter} sau mới thử lại, giống chống trùng (decisions #66): không vì Redis mà chặn khách.
 */
public class RedisChatRateLimiter implements ChatRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisChatRateLimiter.class);
    static final String PREFIX = "omniai:rl:";

    private final StringRedisTemplate redis;
    private final MemoryChatRateLimiter fallback;
    private final Duration retryAfter;
    private final Clock clock;
    private volatile Instant downUntil = Instant.MIN;

    public RedisChatRateLimiter(StringRedisTemplate redis, Duration retryAfter, Clock clock) {
        this.redis = redis;
        this.retryAfter = retryAfter;
        this.clock = clock;
        this.fallback = new MemoryChatRateLimiter(clock);
    }

    @Override
    public long hit(String key, Duration window) {
        if (clock.instant().isBefore(downUntil)) {
            return fallback.hit(key, window);
        }
        String redisKey = PREFIX + key + ":" + window.toSeconds() + ":" + clock.millis() / window.toMillis();
        try {
            Long count = redis.opsForValue().increment(redisKey);
            if (count != null && count == 1L) {
                redis.expire(redisKey, window.multipliedBy(2));
            }
            return count == null ? 1 : count;
        } catch (RuntimeException e) {
            downUntil = clock.instant().plus(retryAfter);
            log.warn("Redis rate limit không dùng được ({}), đếm tạm trong bộ nhớ {} s", e.toString(), retryAfter.toSeconds());
            return fallback.hit(key, window);
        }
    }

    /** true khi đang đếm trong bộ nhớ thay Redis. */
    public boolean degraded() {
        return clock.instant().isBefore(downUntil);
    }
}
