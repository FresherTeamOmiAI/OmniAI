package com.omniai.sync;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.tiktok.TiktokApiException;
import com.omniai.channel.tiktok.TiktokModels;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.channel.tiktok.TiktokTokenManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Đồng bộ khuyến mãi hub → sàn (T-52.1, US-52): admin tạo / sửa / tắt / xoá khuyến mãi qua API thật, worker gửi
 * qua {@code TiktokPromotionConnector} thật; chỉ client gọi TikTok và token manager là giả.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
// Tắt connector Shopee (T-52.2) để giữ ca "kênh không có connector → UNSUPPORTED"; connector Shopee có test riêng.
@TestPropertySource(properties = {"omniai.sync.enabled=false", "omniai.sync.retry-backoff=1ms",
        "omniai.images.base-url=https://test.supabase.co/", "omniai.channels.shopee.sync-enabled=false"})
class PromotionSyncIT {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");
    private static final String SKU = "CERA-CLE-01";
    private static final String TT_PRODUCT = "tt-prod-1";
    private static final String TT_SKU = "tt-sku-1";

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PromotionSyncWorker worker;

    @MockitoBean
    TiktokShopClient tiktok;
    @MockitoBean
    TiktokTokenManager tokens;
    @MockitoBean
    BrainClient brain;

    private final List<Long> created = new ArrayList<>();
    private long productId;

    @BeforeEach
    void setUp() {
        reset(tiktok, tokens);
        when(tokens.activeShopId()).thenReturn(Optional.of("shop-1"));
        when(tiktok.createActivity(anyString(), any())).thenReturn(new TiktokModels.ActivityResult("act-1", "t", "NOT_START", 1, 1));
        when(tiktok.getActivity(anyString(), anyString())).thenReturn(new TiktokModels.Activity("act-1", "t", "NOT_START", 1, 2));
        productId = jdbc.queryForObject("SELECT id FROM product WHERE sku = ?", Long.class, SKU);
        // Sản phẩm đã có trên TikTok (US-50): mã <product_id>:<sku_id>.
        jdbc.update("""
                INSERT INTO product_channel_sync (product_id, channel_code, aspect, status, content_hash, synced_hash,
                       external_id, attempts, next_attempt_at, updated_at)
                VALUES (?, 'TIKTOK', 'PRODUCT', 'SYNCED', 'h', 'h', ?, 1, now(), now())
                ON CONFLICT (product_id, channel_code, aspect) DO UPDATE SET external_id = EXCLUDED.external_id""",
                productId, TT_PRODUCT + ":" + TT_SKU);
    }

    @AfterEach
    void cleanUp() {
        for (Long id : created) {
            jdbc.update("DELETE FROM promotion_channel_sync WHERE promotion_id = ?", id);
            jdbc.update("DELETE FROM promotion WHERE id = ?", id);
        }
    }

    // ---------- helper ----------

    private long price(String channel) {
        return jdbc.queryForObject("SELECT price FROM product_channel WHERE product_id = ? AND channel_code = ?",
                Long.class, productId, channel);
    }

    private Map<String, Object> promotion(String channel, String type, Instant starts, Instant ends) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("channel", channel);
        m.put("type", type);
        m.put("name", "Sale " + type + " " + channel);
        m.put("startsAt", starts.truncatedTo(ChronoUnit.SECONDS).toString());
        m.put("endsAt", ends.truncatedTo(ChronoUnit.SECONDS).toString());
        if ("VOUCHER".equals(type)) {
            m.put("voucherCode", "V" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            m.put("discountAmount", 20_000);
        } else {
            m.put("items", List.of(Map.of("sku", SKU, "salePrice", price(channel) - 10_000)));
        }
        return m;
    }

    private long create(Map<String, Object> body) throws Exception {
        String res = mvc.perform(post("/api/admin/promotions").with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = json.readTree(res).get("id").asLong();
        created.add(id);
        return id;
    }

    private Map<String, Object> row(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM promotion_channel_sync WHERE promotion_id = ?", id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static Instant now() {
        return Instant.now();
    }

    // ---------- test ----------

    @Test
    void flashSaleIsCreatedOnTiktokWithSkuPrice() throws Exception {
        long id = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));
        assertThat(row(id)).containsEntry("status", "PENDING").containsEntry("desired", "LIVE");

        worker.runOnce();

        ArgumentCaptor<TiktokModels.ActivityBody> body = ArgumentCaptor.forClass(TiktokModels.ActivityBody.class);
        verify(tiktok).createActivity(eq("shop-1"), body.capture());
        assertThat(body.getValue().activityType()).isEqualTo("FLASHSALE");
        assertThat(body.getValue().productLevel()).isEqualTo("VARIATION");
        assertThat(body.getValue().title()).endsWith(" #" + id).hasSizeLessThanOrEqualTo(50);
        ArgumentCaptor<TiktokModels.ActivityProductsBody> products = ArgumentCaptor.forClass(TiktokModels.ActivityProductsBody.class);
        verify(tiktok).updateActivityProducts(eq("shop-1"), eq("act-1"), products.capture());
        TiktokModels.ActivityProduct p = products.getValue().products().getFirst();
        assertThat(p.id()).isEqualTo(TT_PRODUCT);
        assertThat(p.skus().getFirst().id()).isEqualTo(TT_SKU);
        assertThat(p.skus().getFirst().activityPriceAmount()).isEqualTo(Long.toString(price("TIKTOK") - 10_000));
        assertThat(row(id)).containsEntry("status", "SYNCED").containsEntry("external_id", "act-1")
                .containsEntry("pushed_skus", TT_SKU);

        mvc.perform(get("/api/admin/sync/promotions?ids=" + id).with(ADMIN))
                .andExpect(jsonPath("$[0].status").value("SYNCED"))
                .andExpect(jsonPath("$[0].externalId").value("act-1"));
    }

    @Test
    void editUpdatesActivityAndDisableDeactivates() throws Exception {
        long id = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));
        worker.runOnce();

        Map<String, Object> changed = promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(3)));
        mvc.perform(put("/api/admin/promotions/" + id).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(changed))).andExpect(status().isOk());
        worker.runOnce();
        verify(tiktok).updateActivity(eq("shop-1"), eq("act-1"), any());
        verify(tiktok, times(1)).createActivity(anyString(), any());

        assertThat(worker.runOnce()).as("không có gì đổi thì không gửi lại").isZero();

        mvc.perform(patch("/api/admin/promotions/" + id + "/enabled").with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        worker.runOnce();
        verify(tiktok).deactivateActivity("shop-1", "act-1");
        assertThat(row(id)).containsEntry("desired", "OFF").containsEntry("status", "SYNCED");
    }

    /** T-58.4 (TC-52-04): bật lại sau khi tắt → activity mới với tiêu đề khác activity cũ (TikTok cấm trùng tiêu đề). */
    @Test
    void reEnableCreatesNewActivityWithDistinctTitle() throws Exception {
        long id = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));
        worker.runOnce();
        mvc.perform(patch("/api/admin/promotions/" + id + "/enabled").with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        worker.runOnce();

        when(tiktok.getActivity(anyString(), eq("act-1"))).thenReturn(new TiktokModels.Activity("act-1", "t", "DEACTIVATED", 1, 2));
        when(tiktok.createActivity(anyString(), any())).thenReturn(new TiktokModels.ActivityResult("act-2", "t", "NOT_START", 1, 1));
        mvc.perform(patch("/api/admin/promotions/" + id + "/enabled").with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isOk());
        worker.runOnce();

        ArgumentCaptor<TiktokModels.ActivityBody> bodies = ArgumentCaptor.forClass(TiktokModels.ActivityBody.class);
        verify(tiktok, times(2)).createActivity(eq("shop-1"), bodies.capture());
        String first = bodies.getAllValues().get(0).title();
        String second = bodies.getAllValues().get(1).title();
        assertThat(first).endsWith(" #" + id);
        assertThat(second).isNotEqualTo(first).matches(".* #" + id + "-[0-9a-z]{1,5}").hasSizeLessThanOrEqualTo(50);
        assertThat(row(id)).containsEntry("desired", "LIVE").containsEntry("status", "SYNCED").containsEntry("external_id", "act-2");
    }

    @Test
    void voucherOnTiktokAndShopeePromotionsAreUnsupportedWebIsIgnored() throws Exception {
        long voucher = create(promotion("TIKTOK", "VOUCHER", now(), now().plus(Duration.ofDays(1))));
        long shopee = create(promotion("SHOPEE", "FLASH_SALE", now().plus(Duration.ofHours(2)), now().plus(Duration.ofDays(1))));
        long web = create(promotion("WEB", "VOUCHER", now(), now().plus(Duration.ofDays(1))));

        worker.runOnce();

        assertThat(row(voucher)).containsEntry("status", "UNSUPPORTED");
        assertThat((String) row(voucher).get("last_error")).contains("không có API tạo voucher");
        assertThat(row(shopee)).containsEntry("status", "UNSUPPORTED");
        assertThat(row(web)).isNull();
        verify(tiktok, never()).createActivity(anyString(), any());
    }

    @Test
    void expiredAndDeletedPromotionsAreDeactivated() throws Exception {
        long id = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));
        worker.runOnce();

        jdbc.update("UPDATE promotion SET starts_at = ?, ends_at = ? WHERE id = ?",
                Timestamp.from(now().minus(Duration.ofDays(2))), Timestamp.from(now().minus(Duration.ofMinutes(1))), id);
        worker.runOnce();
        verify(tiktok).deactivateActivity("shop-1", "act-1");
        assertThat(row(id)).containsEntry("desired", "OFF").containsEntry("status", "SYNCED");

        reset(tiktok);
        when(tiktok.createActivity(anyString(), any())).thenReturn(new TiktokModels.ActivityResult("act-2", "t", "NOT_START", 1, 1));
        long other = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));
        worker.runOnce();
        mvc.perform(delete("/api/admin/promotions/" + other).with(ADMIN)).andExpect(status().is2xxSuccessful());
        worker.runOnce();
        verify(tiktok).deactivateActivity("shop-1", "act-2");
    }

    @Test
    void transientTiktokErrorIsRetried() throws Exception {
        when(tiktok.createActivity(anyString(), any()))
                .thenThrow(new TiktokApiException(36009003, "Internal error", "req", 200))
                .thenReturn(new TiktokModels.ActivityResult("act-9", "t", "NOT_START", 1, 1));
        long id = create(promotion("TIKTOK", "FLASH_SALE", now().plus(Duration.ofHours(1)), now().plus(Duration.ofDays(1))));

        worker.runOnce();
        assertThat(row(id)).containsEntry("status", "PENDING").containsEntry("attempts", 1);

        Thread.sleep(20);
        worker.runOnce();
        assertThat(row(id)).containsEntry("status", "SYNCED").containsEntry("external_id", "act-9");
    }
}
