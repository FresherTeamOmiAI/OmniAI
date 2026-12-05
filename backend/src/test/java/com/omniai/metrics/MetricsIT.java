package com.omniai.metrics;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainResponse;
import com.omniai.brain.BrainUsage;
import com.omniai.channel.MessageRouter;
import com.omniai.channel.simulator.SimulatorAdapter;
import com.omniai.channel.simulator.SimulatorRequest;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-42 (T-42.1): "Given 100 hội thoại, When xem dashboard, Then thấy latency p95 theo kênh và chi phí / hội thoại".
 * Dữ liệu mẫu đặt vào tháng 1/2030 để không lẫn với câu trả lời của các IT khác (DB dùng chung).
 */
@SpringBootTest(properties = {
        "omniai.metrics.free-tier=false",
        "omniai.metrics.usd-vnd=26000",
        "omniai.metrics.pricing.[gemini-test].input-per-1m=1.0",
        "omniai.metrics.pricing.[gemini-test].output-per-1m=10.0"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class MetricsIT {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MessageRouter router;
    @MockitoBean
    BrainClient brainClient;

    private static boolean seeded;

    /** 100 hội thoại TikTok (độ trễ 10, 20, ..., 1000 ms) + 10 hội thoại Shopee (2000 ms) ngày 10–11/01/2030. */
    @BeforeEach
    void seed() {
        if (seeded) {
            return;
        }
        seeded = true;
        jdbc.update("DELETE FROM conversation WHERE external_id LIKE 'metrics-it-%'");
        for (int i = 1; i <= 100; i++) {
            // nửa đầu ngày 10/01, nửa sau ngày 11/01 (giờ VN)
            String at = i <= 50 ? "2030-01-10T03:00:00Z" : "2030-01-11T03:00:00Z";
            conversation("TIKTOK", "metrics-it-tt-" + i, at, i * 10, "gemini-test", 1000, 100);
        }
        for (int i = 1; i <= 10; i++) {
            conversation("SHOPEE", "metrics-it-sp-" + i, "2030-01-10T05:00:00Z", 2000, null, null, null);
        }
        // Ngoài khoảng: 12/01 giờ VN (11/01 17:30 UTC) không được tính khi lọc tới 11/01.
        conversation("TIKTOK", "metrics-it-out", "2030-01-11T17:30:00Z", 99_999, "gemini-test", 1, 1);
    }

    private void conversation(String channel, String externalId, String at, int latency, String model, Integer in,
                              Integer out) {
        long id = jdbc.queryForObject("INSERT INTO conversation (channel, external_id, channel_user_id, started_at, "
                + "last_message_at, message_count) VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz, 2) RETURNING id",
                Long.class, channel, externalId, externalId, at, at);
        jdbc.update("INSERT INTO conversation_message (conversation_id, direction, message_id, text, created_at) "
                + "VALUES (?, 'IN', 'm1', 'hỏi', ?::timestamptz)", id, at);
        jdbc.update("INSERT INTO conversation_message (conversation_id, direction, message_id, text, created_at, "
                + "latency_ms, llm_provider, llm_model, input_tokens, output_tokens) "
                + "VALUES (?, 'OUT', 'm1', 'đáp', ?::timestamptz, ?, ?, ?, ?, ?)",
                id, at, latency, model == null ? "policy" : "gemini", model, in, out);
        // Câu nhân viên (không có số đo) không được tính.
        jdbc.update("INSERT INTO conversation_message (conversation_id, direction, message_id, text, created_at, author) "
                + "VALUES (?, 'OUT', 'agent-1', 'nhân viên', ?::timestamptz, 'AGENT')", id, at);
    }

    @Test
    void p95PerChannelAndCostPerConversation() throws Exception {
        mvc.perform(get("/api/admin/metrics").param("from", "2030-01-10").param("to", "2030-01-11").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.freeTier").value(false))
                .andExpect(jsonPath("$.overall.replies").value(110))
                .andExpect(jsonPath("$.overall.conversations").value(110))
                .andExpect(jsonPath("$.byChannel", hasSize(2)))
                // TikTok: percentile_cont trên 10..1000 → p50 = 505, p95 = 10 + 0,95 × 99 × 10 = 950,5
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.p50Ms").value(505.0))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.p95Ms").value(950.5))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.conversations").value(100))
                // (1000 × 1 + 100 × 10) / 1e6 USD × 26000 = 52đ / câu; 100 câu = 5200đ; 52đ / hội thoại
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.costVnd").value(5200.0))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.costPerConversationVnd").value(52.0))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'TIKTOK')].summary.inputTokens").value(100_000))
                // Shopee: câu không gọi LLM thì có độ trễ nhưng không tốn token
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'SHOPEE')].summary.p95Ms").value(2000.0))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'SHOPEE')].summary.costVnd").value(0.0))
                .andExpect(jsonPath("$.byChannel[?(@.channel == 'SHOPEE')].summary.llmReplies").value(0))
                .andExpect(jsonPath("$.overall.costPerConversationVnd").value(closeTo(47.27, 0.01)))
                .andExpect(jsonPath("$.models[0].model").value("gemini-test"))
                .andExpect(jsonPath("$.models[0].replies").value(100))
                // Theo ngày (giờ VN): 10/01 có TikTok 50 câu + Shopee 10 câu; 11/01 TikTok 50 câu
                .andExpect(jsonPath("$.daily", hasSize(3)))
                .andExpect(jsonPath("$.daily[?(@.date == '2030-01-11')].replies").value(50))
                .andExpect(jsonPath("$.daily[?(@.date == '2030-01-11')].estimatedCostVnd").value(2600.0));

        mvc.perform(get("/api/admin/metrics").param("from", "2030-01-10").param("to", "2030-01-11")
                        .param("channel", "shopee").with(ADMIN))
                .andExpect(jsonPath("$.overall.replies").value(10))
                .andExpect(jsonPath("$.byChannel", hasSize(1)));
        mvc.perform(get("/api/admin/metrics").param("from", "2030-01-12").param("to", "2030-01-12").with(ADMIN))
                .andExpect(jsonPath("$.overall.replies").value(1))
                .andExpect(jsonPath("$.overall.maxMs").value(99_999));
    }

    @Test
    void emptyRangeAndBadInput() throws Exception {
        mvc.perform(get("/api/admin/metrics").param("from", "2031-05-01").param("to", "2031-05-02").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overall.replies").value(0))
                .andExpect(jsonPath("$.overall.p95Ms").doesNotExist())
                .andExpect(jsonPath("$.overall.costPerConversationVnd").doesNotExist())
                .andExpect(jsonPath("$.byChannel", hasSize(0)));
        mvc.perform(get("/api/admin/metrics").param("from", "2030-01-12").param("to", "2030-01-10").with(ADMIN))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/metrics").param("from", "2030-01-01").param("to", "2030-06-01").with(ADMIN))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/metrics").param("from", "10/01/2030").with(ADMIN)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/metrics").param("channel", "ZALO").with(ADMIN)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/metrics").with(ADMIN)).andExpect(status().isOk());
    }

    /** "Số liệu khớp log": router ghi độ trễ + token vào DB đúng như dòng log "Trả lời ... sau N ms". */
    @Test
    void routerStoresLatencyAndTokensMatchingTheLog(CapturedOutput output) {
        when(brainClient.ask(any(), any())).thenReturn(new BrainResponse("Dạ shop gợi ý kem chống nắng ạ.", "gemini",
                List.of(), false, List.of(), new BrainUsage("gemini-3.6-flash", 812, 65)));
        String user = "u-" + UUID.randomUUID();
        String messageId = "m-" + UUID.randomUUID();
        CanonicalMessage m = new SimulatorAdapter(ChannelType.TIKTOK).toCanonical(
                new SimulatorRequest(messageId, user, "Kem chống nắng cho da dầu?"));
        router.handle(m);

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT m.latency_ms, m.llm_provider, m.llm_model, m.input_tokens, m.output_tokens
                  FROM conversation_message m JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.channel_user_id = ? AND m.direction = 'OUT'""", user);
        assertThat(row.get("llm_provider")).isEqualTo("gemini");
        assertThat(row.get("llm_model")).isEqualTo("gemini-3.6-flash");
        assertThat(row.get("input_tokens")).isEqualTo(812);
        assertThat(row.get("output_tokens")).isEqualTo(65);
        Matcher log = Pattern.compile("Trả lời TIKTOK:" + Pattern.quote(messageId)
                + " sau (\\d+) ms \\(provider=gemini, model=gemini-3.6-flash, token vào=812, ra=65\\)").matcher(output.getOut());
        assertThat(log.find()).as("dòng log độ trễ").isTrue();
        assertThat(row.get("latency_ms")).isEqualTo(Integer.parseInt(log.group(1)));

        // Brain lỗi: vẫn có độ trễ (khách vẫn phải chờ), không có token.
        when(brainClient.ask(any(), any())).thenReturn(BrainResponse.unavailable());
        String user2 = "u-" + UUID.randomUUID();
        router.handle(new SimulatorAdapter(ChannelType.TIKTOK).toCanonical(
                new SimulatorRequest("m-" + UUID.randomUUID(), user2, "alo")));
        Map<String, Object> failed = jdbc.queryForMap("""
                SELECT m.latency_ms, m.llm_provider, m.input_tokens FROM conversation_message m
                  JOIN conversation c ON c.id = m.conversation_id WHERE c.channel_user_id = ? AND m.direction = 'OUT'""",
                user2);
        assertThat(failed.get("latency_ms")).isNotNull();
        assertThat(failed.get("llm_provider")).isEqualTo("none");
        assertThat(failed.get("input_tokens")).isNull();
    }
}
