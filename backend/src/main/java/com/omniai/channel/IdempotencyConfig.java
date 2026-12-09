package com.omniai.channel;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;

/**
 * Chọn {@link IdempotencyStore} theo {@code omniai.idempotency.store}: {@code redis} (mặc định, cần Redis của
 * docker-compose) hoặc {@code memory} (một instance, test). Owner: TuTM (T-29.1).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdempotencyConfig.IdempotencyProperties.class)
public class IdempotencyConfig {

    /**
     * @param store       redis | memory
     * @param ttl         giữ khoá bao lâu: sàn gửi lại trong khoảng này thì vẫn bị coi là trùng
     * @param waitTimeout request trùng chờ lượt đầu (ở instance khác) xong tối đa bao lâu
     * @param retryAfter  Redis lỗi thì dùng bộ nhớ trong bao lâu rồi mới thử lại
     */
    @ConfigurationProperties("omniai.idempotency")
    public record IdempotencyProperties(String store, Duration ttl, Duration waitTimeout, Duration retryAfter) {
        public IdempotencyProperties {
            store = store == null || store.isBlank() ? "redis" : store.trim().toLowerCase();
            ttl = ttl == null ? Duration.ofHours(24) : ttl;
            waitTimeout = waitTimeout == null ? Duration.ofSeconds(35) : waitTimeout;
            retryAfter = retryAfter == null ? Duration.ofSeconds(30) : retryAfter;
        }
    }

    @Bean
    IdempotencyStore idempotencyStore(IdempotencyProperties props, ObjectProvider<StringRedisTemplate> redis) {
        return switch (props.store()) {
            case "memory" -> new MemoryIdempotencyStore();
            case "redis" -> new RedisIdempotencyStore(redis.getObject(), props.retryAfter(), Clock.systemUTC());
            default -> throw new IllegalStateException(
                    "omniai.idempotency.store phải là redis hoặc memory, đang là '" + props.store() + "'");
        };
    }
}
