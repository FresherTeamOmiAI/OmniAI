package com.omniai.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giá trị ngắn hạn dùng 1 lần, có hạn (T-29.5): state OAuth TikTok, nơi báo "đã liên kết" của mã OMNI.
 * <p>
 * Lưu ở Redis có TTL, lấy bằng {@code GETDEL}: restart hay chạy nhiều instance vẫn còn và chỉ 1 nơi lấy được.
 * Redis lỗi hoặc cấu hình {@code memory} ({@code omniai.chat.rate-store}) thì lưu trong bộ nhớ như trước,
 * cùng cách {@code WsTicketService}.
 */
@Component
public class ExpiringValues {

    private static final Logger log = LoggerFactory.getLogger(ExpiringValues.class);
    static final String PREFIX = "omniai:exp:";

    private record Entry(String value, Instant until) {
    }

    private final Map<String, Entry> memory = new ConcurrentHashMap<>();
    private final StringRedisTemplate redis;
    private final Clock clock;

    @Autowired
    public ExpiringValues(ObjectProvider<StringRedisTemplate> redis,
                          @Value("${omniai.chat.rate-store:redis}") String store, Clock clock) {
        this("redis".equalsIgnoreCase(store == null ? "" : store.trim()) ? redis.getIfAvailable() : null, clock);
    }

    ExpiringValues(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** Ghi đè nếu khoá đã có. */
    public void put(String key, String value, Duration ttl) {
        if (redis != null) {
            try {
                redis.opsForValue().set(PREFIX + key, value, ttl);
                memory.remove(key);
                return;
            } catch (RuntimeException e) {
                log.warn("Redis không lưu được {} ({}), lưu trong bộ nhớ", key, e.toString());
            }
        }
        Instant now = clock.instant();
        memory.values().removeIf(v -> now.isAfter(v.until()));
        memory.put(key, new Entry(value, now.plus(ttl)));
    }

    /** Đọc mà không xoá (T-58.5: danh sách JWT đã thu hồi). Sai khoá hoặc quá hạn thì rỗng. */
    public Optional<String> peek(String key) {
        Entry local = memory.get(key);
        if (local != null) {
            return clock.instant().isAfter(local.until()) ? Optional.empty() : Optional.of(local.value());
        }
        if (redis != null) {
            try {
                return Optional.ofNullable(redis.opsForValue().get(PREFIX + key));
            } catch (RuntimeException e) {
                log.warn("Redis không đọc được {}: {}", key, e.toString());
            }
        }
        return Optional.empty();
    }

    /** Lấy rồi xoá; sai khoá, đã lấy hoặc quá hạn thì rỗng. */
    public Optional<String> take(String key) {
        Entry local = memory.remove(key);
        if (local != null) {
            return clock.instant().isAfter(local.until()) ? Optional.empty() : Optional.of(local.value());
        }
        if (redis != null) {
            try {
                return Optional.ofNullable(redis.opsForValue().getAndDelete(PREFIX + key));
            } catch (RuntimeException e) {
                log.warn("Redis không đọc được {}: {}", key, e.toString());
            }
        }
        return Optional.empty();
    }
}
