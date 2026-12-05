package com.omniai.channel.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vé mở WebSocket cho khách đã đăng nhập (T-24.7). Trước đây widget đặt JWT 7 ngày vào {@code ?token=} của URL
 * /ws/chat, nên JWT nằm trong log proxy và lịch sử trình duyệt. Giờ widget đổi JWT lấy vé ngẫu nhiên dùng 1 lần,
 * sống {@link #TTL}: lộ vé thì cũng đã hết dùng được.
 * <p>
 * Lưu ở Redis ({@code GETDEL} khi dùng) để mở socket ở instance khác vẫn được; Redis lỗi hoặc cấu hình
 * {@code memory} thì lưu trong bộ nhớ.
 */
@Component
public class WsTicketService {

    private static final Logger log = LoggerFactory.getLogger(WsTicketService.class);
    static final Duration TTL = Duration.ofSeconds(30);
    static final String PREFIX = "omniai:wst:";

    private record Entry(long customerId, Instant until) {
    }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> memory = new ConcurrentHashMap<>();
    private final StringRedisTemplate redis;
    private final Clock clock;

    public WsTicketService(ObjectProvider<StringRedisTemplate> redis,
                           @Value("${omniai.chat.rate-store:redis}") String store, Clock clock) {
        this.redis = "redis".equalsIgnoreCase(store == null ? "" : store.trim()) ? redis.getIfAvailable() : null;
        this.clock = clock;
    }

    public String issue(long customerId) {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (redis != null) {
            try {
                redis.opsForValue().set(PREFIX + ticket, Long.toString(customerId), TTL);
                return ticket;
            } catch (RuntimeException e) {
                log.warn("Redis không lưu được vé WebSocket ({}), lưu trong bộ nhớ", e.toString());
            }
        }
        Instant now = clock.instant();
        memory.values().removeIf(t -> now.isAfter(t.until()));
        memory.put(ticket, new Entry(customerId, now.plus(TTL)));
        return ticket;
    }

    /** Khách của vé; vé chỉ dùng được 1 lần, sai hoặc hết hạn thì rỗng. */
    public Optional<Long> consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        Entry local = memory.remove(ticket);
        if (local != null) {
            return clock.instant().isAfter(local.until()) ? Optional.empty() : Optional.of(local.customerId());
        }
        if (redis != null) {
            try {
                String value = redis.opsForValue().getAndDelete(PREFIX + ticket);
                return value == null ? Optional.empty() : Optional.of(Long.valueOf(value));
            } catch (RuntimeException e) {
                log.warn("Redis không đọc được vé WebSocket: {}", e.toString());
            }
        }
        return Optional.empty();
    }
}
