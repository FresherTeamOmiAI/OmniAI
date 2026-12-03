package com.omniai.order;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.shopee.ShopeeOrderStatusPusher;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-53 (T-53.1): admin xem, xác nhận, huỷ đơn sàn. Pusher SHOPEE thật (T-53.3) được thay bằng bản giả (ghi lại lệnh,
 * có thể bị bảo từ chối); TIKTOK dùng pusher thật, chưa có shop ủy quyền nên sàn "từ chối".
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = "omniai.sync.enabled=false")
@Transactional
class AdminMarketplaceOrderApiTest {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");
    private static final String SKU = "CERA-CLE-01";

    /** Pusher Shopee giả: ghi "confirm:<order>" / "cancel:<order>:<reason>"; {@code reject} = sàn từ chối. */
    static class FakeShopeePusher extends ShopeeOrderStatusPusher {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        volatile boolean reject;

        FakeShopeePusher() {
            super(null);
        }

        @Override
        public String channel() {
            return "SHOPEE";
        }

        @Override
        public String confirm(String externalOrderId) {
            if (reject) {
                throw new IllegalStateException("error_order_status");
            }
            calls.add("confirm:" + externalOrderId);
            return "PROCESSED";
        }

        @Override
        public void cancel(String externalOrderId, String reason) {
            if (reject) {
                throw new IllegalStateException("error_order_status");
            }
            calls.add("cancel:" + externalOrderId + ":" + reason);
        }
    }

    /** Thay pusher Shopee thật (T-53.3) bằng bản giả: test này chỉ kiểm phía hub. */
    static ShopeeOrderStatusPusher shopeeOrderStatusPusher() {
        return new FakeShopeePusher();
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    MarketplaceOrderService orders;
    @TestBean
    ShopeeOrderStatusPusher shopeeOrderStatusPusher;
    FakeShopeePusher shopee;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EntityManager em;
    @MockitoBean
    BrainClient brainClient;

    private long shopeeOrder;
    private long tiktokOrder;
    private String shopeeSn;

    @BeforeEach
    void setUp() {
        shopee = (FakeShopeePusher) shopeeOrderStatusPusher;
        shopee.calls.clear();
        shopee.reject = false;
        jdbc.update("UPDATE product SET stock = 20 WHERE sku = ?", SKU);
        shopeeSn = "ADM-" + UUID.randomUUID().toString().substring(0, 8);
        shopeeOrder = save("SHOPEE", shopeeSn, "READY_TO_SHIP", "556677");
        tiktokOrder = save("TIKTOK", "TT-" + UUID.randomUUID().toString().substring(0, 8), "AWAITING_SHIPMENT", "tt-9");
    }

    private long save(String channel, String sn, String status, String buyer) {
        return orders.save(new MarketplaceOrder(channel, sn, buyer, status, 500_000, Instant.now(), Instant.now(),
                List.of(new MarketplaceOrder.Line(SKU, "Sữa rửa mặt", 250_000, 2)))).orderId();
    }

    private int stock() {
        em.flush();
        return jdbc.queryForObject("SELECT stock FROM product WHERE sku = ?", Integer.class, SKU);
    }

    private String statusOf(long id) {
        em.flush();
        return jdbc.queryForObject("SELECT status FROM customer_order WHERE id = ?", String.class, id);
    }

    @Test
    void listsOnlyMarketplaceOrdersWithAllowedActions() throws Exception {
        mvc.perform(get("/api/admin/orders").param("channel", "SHOPEE").param("status", "READY_TO_SHIP")
                        .param("size", "100").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == " + shopeeOrder + ")].buyer").value("***677"))
                .andExpect(jsonPath("$.items[?(@.id == " + shopeeOrder + ")].canConfirm").value(true))
                .andExpect(jsonPath("$.items[?(@.id == " + shopeeOrder + ")].items[0].sku").value(SKU))
                .andExpect(jsonPath("$.items[?(@.channel != 'SHOPEE')]").isEmpty());
        // TikTok có pusher từ T-53.2 (TiktokOrderStatusPusher): có nút
        mvc.perform(get("/api/admin/orders").param("channel", "TIKTOK").param("size", "100").with(ADMIN))
                .andExpect(jsonPath("$.items[?(@.id == " + tiktokOrder + ")].canConfirm").value(true))
                .andExpect(jsonPath("$.items[?(@.id == " + tiktokOrder + ")].canCancel").value(true));
        mvc.perform(get("/api/admin/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void confirmPushesToMarketplaceThenUpdatesHub() throws Exception {
        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/confirm").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSED"))
                .andExpect(jsonPath("$.canConfirm").value(false))
                .andExpect(jsonPath("$.canCancel").value(true));
        assertThat(shopee.calls).containsExactly("confirm:" + shopeeSn);
        assertThat(statusOf(shopeeOrder)).isEqualTo("PROCESSED");

        // Xác nhận lần 2: không hợp lệ, không gọi sàn
        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/confirm").with(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("order_action_not_allowed"));
        assertThat(shopee.calls).hasSize(1);
    }

    @Test
    void cancelPushesThenRestoresStockOnce() throws Exception {
        assertThat(stock()).isEqualTo(16); // 2 đơn về (Shopee, TikTok) mỗi đơn trừ 2

        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/cancel").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"OUT_OF_STOCK\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(shopee.calls).containsExactly("cancel:" + shopeeSn + ":OUT_OF_STOCK");
        assertThat(stock()).isEqualTo(18);

        // Sàn gửi webhook huỷ về sau: trùng trạng thái, không cộng thêm
        orders.save(new MarketplaceOrder("SHOPEE", shopeeSn, "556677", "CANCELLED", 500_000, Instant.now(),
                Instant.now().plusSeconds(5), List.of(new MarketplaceOrder.Line(SKU, "Sữa rửa mặt", 250_000, 2))));
        assertThat(stock()).isEqualTo(18);
        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/cancel").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"OUT_OF_STOCK\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void marketplaceRejectionChangesNothing() throws Exception {
        shopee.reject = true;
        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/cancel").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"CUSTOMER_REQUEST\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("marketplace_rejected"));
        assertThat(statusOf(shopeeOrder)).isEqualTo("READY_TO_SHIP");
        assertThat(stock()).isEqualTo(16);
    }

    @Test
    void tiktokWithoutAuthorizedShopAndBadInputAreRefused() throws Exception {
        // Chưa có shop TikTok nào ủy quyền trong test: TiktokOrderStatusPusher ném OrderStatusPushFailed -> 502, hub không đổi.
        mvc.perform(post("/api/admin/orders/" + tiktokOrder + "/confirm").with(ADMIN))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("marketplace_rejected"));
        assertThat(statusOf(tiktokOrder)).isEqualTo("AWAITING_SHIPMENT");

        mvc.perform(post("/api/admin/orders/" + shopeeOrder + "/cancel").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"SAI\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/admin/orders/999999999/confirm").with(ADMIN))
                .andExpect(status().isNotFound());
        assertThat(shopee.calls).isEmpty();
    }
}
