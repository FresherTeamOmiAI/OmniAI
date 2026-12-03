package com.omniai.channel;

import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.channel.simulator.SimulatorAdapter;
import com.omniai.channel.simulator.SimulatorRequest;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationRecorder;
import com.omniai.conversation.TurnHistory;
import com.omniai.policy.PolicyEngine;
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
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-29.1: hai instance backend dùng chung một Redis (cùng image với docker-compose) thì một tin chỉ được trả lời
 * một lần. Mỗi "instance" là một MessageRouter riêng, có bộ nhớ riêng, chỉ chung Redis.
 */
class RedisIdempotencyIT {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    private static final IdempotencyConfig.IdempotencyProperties PROPS =
            new IdempotencyConfig.IdempotencyProperties("redis", Duration.ofMinutes(5), Duration.ofSeconds(10),
                    Duration.ofSeconds(30));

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

    private static RedisIdempotencyStore store() {
        return new RedisIdempotencyStore(redis, Duration.ofSeconds(30), Clock.systemUTC());
    }

    private static MessageRouter instance(BrainClient brain) {
        return new MessageRouter(brain, new PolicyEngine("../shared/policies"), ConversationRecorder.NOOP,
                TurnHistory.NONE, null, null, store(), PROPS, null);
    }

    private static CanonicalMessage message(String id) {
        return new SimulatorAdapter(ChannelType.SHOPEE)
                .toCanonical(new SimulatorRequest(id, "u1", "Shop có kênh nào khác rẻ hơn không?"));
    }

    @Test
    void sameMessageOnTwoInstancesAsksBrainOnceAndBothGetTheSameReply() throws Exception {
        CountDownLatch brainEntered = new CountDownLatch(1);
        CountDownLatch releaseBrain = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        BrainClient slowBrain = (m, history) -> {
            calls.incrementAndGet();
            brainEntered.countDown();
            try {
                releaseBrain.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // Có link để câu SHOPEE bị chặn: violations phải qua được Redis (JSON) nguyên vẹn.
            return new BrainResponse("Bạn đặt trên website https://omni-demo.local cho rẻ nhé", "test", List.of(), false);
        };
        MessageRouter a = instance(slowBrain);
        MessageRouter b = instance(slowBrain);
        String id = "redis-race-" + System.nanoTime();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<BotReply> first = pool.submit(() -> a.handle(message(id)));
            assertThat(brainEntered.await(5, TimeUnit.SECONDS)).isTrue();
            Future<BotReply> second = pool.submit(() -> b.handle(message(id)));
            Thread.sleep(200);
            assertThat(second.isDone()).isFalse();
            releaseBrain.countDown();

            BotReply fromA = first.get(10, TimeUnit.SECONDS);
            BotReply fromB = second.get(10, TimeUnit.SECONDS);
            assertThat(fromB).isEqualTo(fromA);
            assertThat(fromA.blocked()).isTrue();
            assertThat(fromA.violations()).isNotEmpty();
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void failedTurnIsReleasedSoTheOtherInstanceCanRetry() {
        AtomicInteger calls = new AtomicInteger();
        PolicyEngine crashOnce = new PolicyEngine("../shared/policies") {
            @Override
            public com.omniai.policy.PolicyResult apply(ChannelType channel, String text) {
                if (calls.incrementAndGet() == 1) {
                    throw new IllegalStateException("policy hỏng lần đầu");
                }
                return super.apply(channel, text);
            }
        };
        BrainClient brain = (m, h) -> new BrainResponse("Chào bạn", "test", List.of(), false);
        MessageRouter a = new MessageRouter(brain, crashOnce, ConversationRecorder.NOOP, TurnHistory.NONE, null, null,
                store(), PROPS, null);
        MessageRouter b = instance(brain);
        String id = "redis-retry-" + System.nanoTime();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> a.handle(message(id)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(b.handle(message(id)).finalText()).isEqualTo("Chào bạn");
    }

    @Test
    void claimIsExclusiveAcrossStoresAndExpires() throws Exception {
        RedisIdempotencyStore one = store();
        RedisIdempotencyStore two = store();
        String key = "tiktok:notification:" + System.nanoTime();

        assertThat(one.claim(key, Duration.ofSeconds(1))).isTrue();
        assertThat(two.claim(key, Duration.ofSeconds(1))).isFalse();
        assertThat(redis.getExpire(RedisIdempotencyStore.PREFIX + key)).isPositive();

        Thread.sleep(1_200);
        assertThat(two.claim(key, Duration.ofSeconds(1))).isTrue();
    }

    @Test
    void redisDownFallsBackToMemoryWithoutBlocking() {
        // Cổng không có Redis: claim vẫn chạy (chống trùng trong instance), lần sau không chờ timeout nữa.
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1));
        dead.afterPropertiesSet();
        dead.start();
        try {
            RedisIdempotencyStore s = new RedisIdempotencyStore(new StringRedisTemplate(dead), Duration.ofSeconds(30),
                    Clock.systemUTC());
            assertThat(s.claim("k", Duration.ofMinutes(1))).isTrue();
            assertThat(s.degraded()).isTrue();
            long started = System.nanoTime();
            assertThat(s.claim("k", Duration.ofMinutes(1))).isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(100));
        } finally {
            dead.destroy();
        }
    }
}
