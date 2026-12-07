package com.omniai.channel.tiktok;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.credential.ChannelCredential;
import com.omniai.channel.credential.ChannelCredentialRepository;
import com.omniai.channel.tiktok.TiktokModels.TokenData;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T-29.5 trên Postgres thật: 2 "instance" (2 TiktokTokenManager, mỗi cái 1 khoá trong JVM riêng, chung DB) cùng
 * refresh 1 shop thì chỉ gọi sàn 1 lần; NEEDS_REAUTH vẫn được lưu dù refresh ném lỗi.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class TiktokRefreshLockIT {

    private static final TiktokProperties PROPS = new TiktokProperties("app", "secret", "http://sim", "http://cb",
            "http://hook", Duration.ofMinutes(5), 40, Duration.ofSeconds(5), 3, Duration.ofMillis(1),
            Duration.ofMinutes(5), 4, Duration.ofMillis(1));

    @MockitoBean
    BrainClient brain;

    @Autowired
    ChannelCredentialRepository credentials;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private String shop;

    @BeforeEach
    void setUp() {
        shop = "lock-it-" + UUID.randomUUID().toString().substring(0, 8);
        ChannelCredential c = new ChannelCredential();
        c.setChannel(ChannelType.TIKTOK);
        c.setShopId(shop);
        c.setAccessToken("old");
        // Sắp hết hạn: cả 2 instance đều thấy cần refresh trước khi gọi.
        c.setAccessExpiresAt(Instant.now().plus(Duration.ofMinutes(1)));
        c.setRefreshToken("refresh-old");
        c.setRefreshExpiresAt(Instant.now().plus(Duration.ofDays(30)));
        credentials.save(c);
    }

    @AfterEach
    void tearDown() {
        credentials.findByChannelAndShopId(ChannelType.TIKTOK, shop).ifPresent(credentials::delete);
    }

    private TiktokTokenManager instance(TiktokApi api) {
        return new TiktokTokenManager(credentials, api, PROPS, Clock.systemUTC(),
                new PgTiktokRefreshLock(jdbc, transactions));
    }

    private static TokenData token(String access) {
        Instant now = Instant.now();
        return new TokenData(access, now.plus(Duration.ofDays(7)).getEpochSecond(), "refresh-" + access,
                now.plus(Duration.ofDays(365)).getEpochSecond(), "open", "Shop", "VN", 0, List.of());
    }

    @Test
    void twoInstancesRefreshingTheSameShopCallThePlatformOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TiktokApi api = mock(TiktokApi.class);
        when(api.refreshToken("refresh-old")).thenAnswer(inv -> {
            calls.incrementAndGet();
            Thread.sleep(300); // đủ lâu để instance kia chắc chắn đang chờ khoá
            return token("new");
        });
        // refresh-new: chỉ có nếu instance thứ 2 refresh lại bằng refresh token mới (tức là gọi sàn lần 2).
        when(api.refreshToken("refresh-new")).thenAnswer(inv -> {
            calls.incrementAndGet();
            return token("newer");
        });
        List<TiktokTokenManager> instances = List.of(instance(api), instance(api));

        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                TiktokTokenManager m = instances.get(i % 2);
                results.add(pool.submit(() -> {
                    start.await();
                    return m.withCredential(shop, ChannelCredential::getAccessToken);
                }));
            }
            start.countDown();
            for (Future<String> f : results) {
                assertThat(f.get()).isEqualTo("new");
            }
        }
        assertThat(calls).hasValue(1);
        assertThat(credentials.findByChannelAndShopId(ChannelType.TIKTOK, shop).orElseThrow().getAccessToken())
                .isEqualTo("new");
    }

    @Test
    void expiredRefreshTokenIsPersistedAsNeedsReauth() {
        TiktokApi api = mock(TiktokApi.class);
        when(api.refreshToken("refresh-old")).thenThrow(new TiktokApiException(
                TiktokErrorCode.REFRESH_TOKEN_EXPIRED.code(), "expired", "REQ", 200));

        assertThatThrownBy(() -> instance(api).withCredential(shop, ChannelCredential::getAccessToken))
                .isInstanceOf(TiktokTokenManager.NotAuthorizedException.class);
        assertThat(credentials.findByChannelAndShopId(ChannelType.TIKTOK, shop).orElseThrow().getStatus())
                .isEqualTo(ChannelCredential.Status.NEEDS_REAUTH);
    }
}
