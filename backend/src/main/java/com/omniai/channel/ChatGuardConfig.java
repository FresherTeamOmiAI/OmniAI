package com.omniai.channel;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;

/** Cấu hình {@link ChatGuard} (T-24.4): {@code omniai.chat.*}, env {@code CHAT_RATE_*}, {@code CHAT_MAX_CHARS}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ChatGuardConfig.ChatGuardProperties.class)
public class ChatGuardConfig {

    /**
     * @param rateStore   redis | memory (mặc định theo IDEMPOTENCY_STORE: máy không có Redis đặt memory một lần là đủ)
     * @param perMinute   tin/phút mỗi người gửi
     * @param perDay      tin/ngày mỗi người gửi
     * @param ipPerMinute tin/phút mỗi IP của khách WEB chưa đăng nhập
     * @param maxChars    độ dài tối đa 1 tin (ký tự Unicode)
     * @param retryAfter  Redis lỗi thì đếm trong bộ nhớ bao lâu rồi mới thử lại
     */
    @ConfigurationProperties("omniai.chat")
    public record ChatGuardProperties(String rateStore, Integer perMinute, Integer perDay, Integer ipPerMinute,
                                      Integer maxChars, Duration retryAfter) {
        public ChatGuardProperties {
            rateStore = rateStore == null || rateStore.isBlank() ? "redis" : rateStore.trim().toLowerCase();
            perMinute = perMinute == null ? 12 : perMinute;
            perDay = perDay == null ? 300 : perDay;
            ipPerMinute = ipPerMinute == null ? 60 : ipPerMinute;
            maxChars = maxChars == null ? 1000 : maxChars;
            retryAfter = retryAfter == null ? Duration.ofSeconds(30) : retryAfter;
        }
    }

    @Bean
    ChatRateLimiter chatRateLimiter(ChatGuardProperties props, ObjectProvider<StringRedisTemplate> redis) {
        return switch (props.rateStore()) {
            case "memory" -> new MemoryChatRateLimiter();
            case "redis" -> new RedisChatRateLimiter(redis.getObject(), props.retryAfter(), Clock.systemUTC());
            default -> throw new IllegalStateException(
                    "omniai.chat.rate-store phải là redis hoặc memory, đang là '" + props.rateStore() + "'");
        };
    }

    @Bean
    ChatGuard chatGuard(ChatRateLimiter limiter, ChatGuardProperties props) {
        return new ChatGuard(limiter, props.perMinute(), props.perDay(), props.ipPerMinute(), props.maxChars());
    }
}
