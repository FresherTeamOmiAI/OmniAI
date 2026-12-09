package com.omniai.channel;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rate limit trên Redis (T-24.4): 2 instance backend đếm chung 1 bộ đếm, khoá có hạn; Redis chết thì đếm tạm trong bộ
 * nhớ chứ không chặn khách.
 */
class RedisChatRateLimiterIT {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    @BeforeAll
    static void start() {
        REDIS.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void stop() {
        factory.destroy();
        REDIS.stop();
    }

    @Test
    void twoInstancesShareOneCounterThatExpires() {
        RedisChatRateLimiter a = new RedisChatRateLimiter(redis, Duration.ofSeconds(30), Clock.systemUTC());
        RedisChatRateLimiter b = new RedisChatRateLimiter(redis, Duration.ofSeconds(30), Clock.systemUTC());
        String key = "u:SHOPEE:" + UUID.randomUUID();

        assertThat(a.hit(key, Duration.ofMinutes(1))).isEqualTo(1);
        assertThat(b.hit(key, Duration.ofMinutes(1))).isEqualTo(2);
        assertThat(a.hit(key, Duration.ofMinutes(1))).isEqualTo(3);

        assertThat(redis.keys(RedisChatRateLimiter.PREFIX + key + "*"))
                .singleElement()
                .satisfies(k -> assertThat(redis.getExpire(k)).isPositive().isLessThanOrEqualTo(120));
    }

    @Test
    void brokenRedisFallsBackToMemoryInsteadOfBlockingCustomers() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        dead.afterPropertiesSet();
        dead.start();
        try {
            RedisChatRateLimiter limiter = new RedisChatRateLimiter(new StringRedisTemplate(dead), Duration.ofSeconds(30),
                    Clock.systemUTC());
            assertThat(limiter.hit("u:WEB:x", Duration.ofMinutes(1))).isEqualTo(1);
            assertThat(limiter.degraded()).isTrue();
            assertThat(limiter.hit("u:WEB:x", Duration.ofMinutes(1))).isEqualTo(2);
        } finally {
            dead.destroy();
        }
    }
}
