package com.omniai.inbox;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-29.4 trên Postgres thật: event trùng → 1 dòng; xử lý lỗi → thử lại → DONE; lease hết hạn → nhận lại; hết lượt →
 * DEAD; admin thử lại DEAD. Worker dựng tay với đồng hồ chỉnh được và handler giả của kênh SHOPEE.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class InboxIT {

    /**
     * Đồng hồ chỉnh được: thử lại / lease phụ thuộc thời gian. Bắt đầu từ giờ thật (không cố định ngày), vì API admin
     * (bean thật) ghi {@code next_attempt_at} theo đồng hồ thật: mốc cố định trong quá khứ làm dòng vừa thử lại chưa
     * tới hạn với worker của test.
     */
    static final class TestClock extends Clock {
        private Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Handler giả: lỗi {@code failures} lần đầu rồi thành công; ghi lại payload đã xử lý. */
    static final class FlakyHandler implements InboxHandler {
        final AtomicInteger failures = new AtomicInteger();
        final List<String> handled = new ArrayList<>();
        RuntimeException error = new IllegalStateException("simulator tắt");

        @Override
        public String channel() {
            return "SHOPEE";
        }

        @Override
        public void handle(String payload) {
            if (failures.getAndDecrement() > 0) {
                throw error;
            }
            handled.add(payload);
        }
    }

    private static final InboxProperties PROPS = new InboxProperties(false, 250, Duration.ofMinutes(2), 3,
            Duration.ofSeconds(2), 4, Duration.ofDays(7), Duration.ofDays(30));

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @MockitoBean
    BrainClient brain;

    private TestClock clock;
    private InboxStore store;
    private FlakyHandler handler;
    private InboxWorker worker;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM inbound_event");
        clock = new TestClock();
        store = new InboxStore(jdbc, clock);
        handler = new FlakyHandler();
        worker = new InboxWorker(store, List.of(handler), PROPS, clock);
    }

    private String stateOf(String key) {
        return jdbc.queryForObject("SELECT status FROM inbound_event WHERE channel_code = 'SHOPEE' AND event_key = ?",
                String.class, key);
    }

    private int attempts(String key) {
        return jdbc.queryForObject("SELECT attempts FROM inbound_event WHERE channel_code = 'SHOPEE' AND event_key = ?",
                Integer.class, key);
    }

    @Test
    void duplicateEventIsOneRowAndHandledOnce() {
        assertThat(store.accept("SHOPEE", "shop-1:m-1", "{\"a\":1}")).isTrue();
        assertThat(store.accept("SHOPEE", "shop-1:m-1", "{\"a\":1}")).isFalse();
        // Cùng mã tin ở kênh khác là event khác
        assertThat(store.accept("TIKTOK", "shop-1:m-1", "{}")).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inbound_event WHERE channel_code = 'SHOPEE'", Integer.class))
                .isEqualTo(1);

        worker.drain();
        assertThat(handler.handled).containsExactly("{\"a\":1}");
        assertThat(stateOf("shop-1:m-1")).isEqualTo("DONE");
        // Sàn gửi lại sau khi đã xong: vẫn trùng, không xử lý lại
        assertThat(store.accept("SHOPEE", "shop-1:m-1", "{\"a\":1}")).isFalse();
        worker.drain();
        assertThat(handler.handled).hasSize(1);
    }

    @Test
    void failureIsRetriedWithBackoffThenDone() {
        handler.failures.set(1);
        store.accept("SHOPEE", "k-retry", "p");

        worker.drain();
        assertThat(stateOf("k-retry")).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM inbound_event WHERE event_key = 'k-retry'", String.class))
                .contains("simulator tắt");
        // Chưa tới giờ hẹn (2 s) thì chưa nhận lại
        worker.drain();
        assertThat(handler.handled).isEmpty();

        clock.advance(Duration.ofSeconds(2));
        worker.drain();
        assertThat(handler.handled).containsExactly("p");
        assertThat(stateOf("k-retry")).isEqualTo("DONE");
        assertThat(attempts("k-retry")).isEqualTo(2);
    }

    @Test
    void expiredLeaseIsClaimedAgainAndOldWorkerCannotOverwrite() {
        store.accept("SHOPEE", "k-lease", "p");
        Instant now = clock.instant();
        // Worker A nhận rồi "chết" (không ghi kết quả)
        List<InboxStore.Claimed> first = store.claimDue(now, now.plus(PROPS.lease()), 10);
        assertThat(first).hasSize(1);
        assertThat(store.claimDue(now, now.plus(PROPS.lease()), 10)).as("đang giữ lease").isEmpty();

        clock.advance(PROPS.lease());
        worker.drain(); // worker B nhận lại
        assertThat(handler.handled).containsExactly("p");
        assertThat(stateOf("k-lease")).isEqualTo("DONE");
        assertThat(attempts("k-lease")).isEqualTo(2);
        // Worker A tỉnh dậy ghi lỗi: không đè kết quả của lượt mới
        assertThat(store.markFailed(first.getFirst(), "muộn", null)).isFalse();
        assertThat(stateOf("k-lease")).isEqualTo("DONE");
    }

    @Test
    void lastAttemptFailureGoesDeadAndAdminCanRetry() throws Exception {
        handler.failures.set(10);
        store.accept("SHOPEE", "k-dead", "p");
        for (int i = 0; i < PROPS.maxAttempts(); i++) {
            worker.drain();
            clock.advance(Duration.ofMinutes(1));
        }
        assertThat(stateOf("k-dead")).isEqualTo("DEAD");
        assertThat(attempts("k-dead")).isEqualTo(PROPS.maxAttempts());
        worker.drain();
        assertThat(handler.failures.get()).as("DEAD không bị nhận nữa").isEqualTo(10 - PROPS.maxAttempts());

        long id = jdbc.queryForObject("SELECT id FROM inbound_event WHERE event_key = 'k-dead'", Long.class);
        mvc.perform(get("/api/admin/inbox/summary").with(httpBasic("admin", "admin")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.DEAD").value(1));
        mvc.perform(get("/api/admin/inbox").param("status", "dead").with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].eventKey").value("k-dead"))
                .andExpect(jsonPath("$.items[0].payload").doesNotExist());
        mvc.perform(get("/api/admin/inbox").with(httpBasic("admin", "sai"))).andExpect(status().isUnauthorized());

        handler.failures.set(0);
        mvc.perform(post("/api/admin/inbox/{id}/retry", id).with(httpBasic("admin", "admin")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        mvc.perform(post("/api/admin/inbox/{id}/retry", id).with(httpBasic("admin", "admin")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("inbox_not_dead"));
        worker.drain();
        assertThat(stateOf("k-dead")).isEqualTo("DONE");
    }

    @Test
    void permanentErrorAndUnknownChannelGoDeadAtOnce() {
        handler.failures.set(1);
        handler.error = new InboxHandler.Permanent("payload hỏng", null);
        store.accept("SHOPEE", "k-perm", "p");
        store.accept("WEB", "k-web", "p"); // không có handler cho WEB
        worker.drain();
        assertThat(stateOf("k-perm")).isEqualTo("DEAD");
        assertThat(attempts("k-perm")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM inbound_event WHERE event_key = 'k-web'", String.class))
                .isEqualTo("DEAD");
    }

    @Test
    void purgeDropsOldDoneAndDeadOnly() {
        store.accept("SHOPEE", "k-old", "p");
        worker.drain();
        store.accept("SHOPEE", "k-new", "p");
        clock.advance(Duration.ofDays(8));
        assertThat(store.purge(clock.instant().minus(PROPS.doneRetention()), clock.instant().minus(PROPS.deadRetention())))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT event_key FROM inbound_event", String.class)).containsExactly("k-new");
    }
}
