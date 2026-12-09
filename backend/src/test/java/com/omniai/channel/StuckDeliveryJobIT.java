package com.omniai.channel;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.common.ChannelType;
import com.omniai.conversation.ConversationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-29.5 trên Postgres thật: câu bot còn RETRYING (app tắt giữa lượt thử lại trong bộ nhớ) được job của lần chạy sau
 * gửi lại đúng 1 lần, kể cả khi 2 instance cùng chạy job; hết lượt thì FAILED + chuyển nhân viên.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class StuckDeliveryJobIT {

    private static final Duration RESEND_AFTER = Duration.ofMinutes(2);

    /** Kênh giả TIKTOK: ghi lại câu đã gửi, lỗi {@code failures} lần đầu. */
    static final class FakeSender implements ChannelSender {
        final List<String> sent = new CopyOnWriteArrayList<>();
        final List<Map<String, Object>> metadata = new CopyOnWriteArrayList<>();
        final AtomicInteger failures = new AtomicInteger();
        volatile long delayMs;

        @Override
        public ChannelType channel() {
            return ChannelType.TIKTOK;
        }

        @Override
        public void sendText(String channelUserId, Map<String, Object> meta, String text) {
            if (failures.getAndDecrement() > 0) {
                throw new IllegalStateException("sàn 503");
            }
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            sent.add(text);
            metadata.add(meta);
        }
    }

    @MockitoBean
    BrainClient brain;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    PlatformTransactionManager transactions;

    private StuckDeliveryJob job(FakeSender sender, int maxAttempts) {
        return new StuckDeliveryJob(jdbc, conversations, List.of(sender), transactions, Clock.systemUTC(), false,
                RESEND_AFTER, maxAttempts);
    }

    /** Hội thoại TikTok + câu bot RETRYING tạo {@code age} trước; trả id câu. */
    private long retryingReply(String text, Duration age) {
        String cv = "cv-" + UUID.randomUUID();
        Instant at = Instant.now().minus(age);
        Long conversationId = jdbc.queryForObject("""
                INSERT INTO conversation (channel, external_id, channel_user_id, started_at, last_message_at,
                                          message_count, channel_meta)
                VALUES ('TIKTOK', ?, ?, ?, ?, 2, ?) RETURNING id
                """, Long.class, "tiktok:" + cv, "buyer-" + cv, Timestamp.from(at), Timestamp.from(at),
                "{\"shopId\":\"shop-1\",\"tiktokConversationId\":\"" + cv + "\"}");
        return jdbc.queryForObject("""
                INSERT INTO conversation_message (conversation_id, direction, message_id, text, created_at,
                                                  delivery_status, delivery_attempts, delivery_error)
                VALUES (?, 'OUT', ?, ?, ?, 'RETRYING', 2, 'sàn 503') RETURNING id
                """, Long.class, conversationId, "m-" + cv, text, Timestamp.from(at));
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("""
                SELECT m.delivery_status, m.delivery_attempts, m.delivery_error, m.handoff, c.handoff_status,
                       c.handoff_reason
                  FROM conversation_message m JOIN conversation c ON c.id = m.conversation_id WHERE m.id = ?
                """, id);
    }

    @Test
    void retryingReplyIsResentAfterRestartExactlyOnce() {
        FakeSender sender = new FakeSender();
        long id = retryingReply("Dạ serum này còn hàng ạ", Duration.ofMinutes(10));

        job(sender, 6).resendStuck();
        // Lọc theo câu: DB dùng chung với test khác, job có thể nhặt cả câu RETRYING của test đó.
        assertThat(sender.sent.stream().filter("Dạ serum này còn hàng ạ"::equals)).hasSize(1);
        assertThat(sender.metadata.get(sender.sent.indexOf("Dạ serum này còn hàng ạ")))
                .containsEntry("shopId", "shop-1").containsKey("tiktokConversationId");
        Map<String, Object> r = row(id);
        assertThat(r.get("delivery_status")).isEqualTo("SENT");
        assertThat(r.get("delivery_attempts")).isEqualTo(3);
        assertThat(r.get("delivery_error")).isNull();

        job(sender, 6).resendStuck();
        assertThat(sender.sent.stream().filter("Dạ serum này còn hàng ạ"::equals)).hasSize(1);
    }

    @Test
    void recentRetryingReplyIsLeftToTheInMemoryRetry() {
        FakeSender sender = new FakeSender();
        long id = retryingReply("Câu vừa lỗi", Duration.ofSeconds(5));

        job(sender, 6).resendStuck();
        assertThat(sender.sent).doesNotContain("Câu vừa lỗi");
        assertThat(row(id).get("delivery_status")).isEqualTo("RETRYING");
        jdbc.update("UPDATE conversation_message SET delivery_status = 'SENT' WHERE id = ?", id);
    }

    @Test
    void twoInstancesRunningTheJobSendOnce() throws Exception {
        FakeSender sender = new FakeSender();
        sender.delayMs = 200;
        long id = retryingReply("Câu chỉ gửi 1 lần", Duration.ofMinutes(10));
        StuckDeliveryJob a = job(sender, 6);
        StuckDeliveryJob b = job(sender, 6);

        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> fa = pool.submit(() -> {
                start.await();
                return a.resendStuck();
            });
            Future<Integer> fb = pool.submit(() -> {
                start.await();
                return b.resendStuck();
            });
            start.countDown();
            fa.get();
            fb.get();
        }
        assertThat(sender.sent.stream().filter("Câu chỉ gửi 1 lần"::equals)).hasSize(1);
        assertThat(row(id).get("delivery_status")).isEqualTo("SENT");
    }

    @Test
    void failingUntilMaxAttemptsHandsOffToAgent() {
        FakeSender sender = new FakeSender();
        sender.failures.set(10);
        long id = retryingReply("Câu không gửi được", Duration.ofMinutes(10));

        job(sender, 4).resendStuck(); // lần 3: lỗi, còn lượt
        assertThat(row(id).get("delivery_status")).isEqualTo("RETRYING");
        job(sender, 4).resendStuck(); // lần 4 = max: FAILED

        Map<String, Object> r = row(id);
        assertThat(r.get("delivery_status")).isEqualTo("FAILED");
        assertThat(r.get("delivery_attempts")).isEqualTo(4);
        assertThat(r.get("handoff")).isEqualTo(true);
        assertThat(r.get("handoff_status")).isEqualTo("WAITING");
        assertThat(r.get("handoff_reason")).isEqualTo("DELIVERY_FAILED");
        assertThat(sender.sent).doesNotContain("Câu không gửi được");
    }
}
