package com.omniai.channel;

import com.omniai.inbox.InboxWorker;
import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.shopee.ShopeeApiClient;
import com.omniai.channel.shopee.ShopeeOrderConnector;
import com.omniai.channel.tiktok.TiktokModels;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.channel.tiktok.TiktokSigner;
import com.omniai.channel.tiktok.TiktokWebhookType;
import com.omniai.order.MarketplaceOrderEvents;
import com.omniai.order.MarketplaceOrderService.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Đơn sàn về hub (T-51.3, US-51): TikTok đi trọn đường webhook có ký → 200 → xử lý nền → Get Order Detail (giả) →
 * DB; Shopee qua connector với get_order_detail giả. Kiểm chống trùng, sai thứ tự, gộp line item TikTok, SKU lạ.
 */
@SpringBootTest(properties = {"omniai.tiktok.app-key=test-app", "omniai.tiktok.app-secret=test-secret"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, MarketplaceOrderIT.EventLogConfig.class})
class MarketplaceOrderIT {

    /**
     * Ghi event đơn sàn từ mọi thread. Không dùng {@code @RecordApplicationEvents}: nó chỉ thấy event của thread test
     * (và thread con tạo trong lúc test chạy), mà webhook TikTok xử lý trên pool thread có thể đã được tạo từ lớp test
     * khác dùng chung context, nên chạy cả bộ thì event bị mất.
     */
    static class OrderEventLog {
        private final List<Object> events = new CopyOnWriteArrayList<>();

        @EventListener
        void received(MarketplaceOrderEvents.Received event) {
            events.add(event);
        }

        @EventListener
        void statusChanged(MarketplaceOrderEvents.StatusChanged event) {
            events.add(event);
        }

        <T> Stream<T> stream(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EventLogConfig {
        @Bean
        OrderEventLog orderEventLog() {
            return new OrderEventLog();
        }
    }

    private static final String WEBHOOK = "/api/channels/tiktok/webhook";
    private static final String SHOP = "7494049642642441621";
    private static final String HUB_SKU = "CERA-CLE-01";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ShopeeOrderConnector shopee;
    @Autowired
    OrderEventLog events;
    @Autowired
    InboxWorker inbox;

    @MockitoBean
    TiktokShopClient tiktok;
    @MockitoBean
    ShopeeApiClient shopeeApi;
    @MockitoBean
    BrainClient brain;

    private final JsonMapper json = JsonMapper.builder().build();
    private String orderId;

    @BeforeEach
    void setUp() {
        reset(tiktok, shopeeApi);
        jdbc.update("DELETE FROM inbound_event"); // event dở của lớp test khác không được xử lý bằng mock ở đây
        orderId = Long.toString(Math.abs(UUID.randomUUID().getMostSignificantBits()));
    }

    // ---------- TikTok ----------

    private static TiktokModels.OrderLineItem line(String sellerSku, String price) {
        return new TiktokModels.OrderLineItem(UUID.randomUUID().toString(), "sku-1", "prod-1", "CeraVe Cleanser",
                sellerSku, price, price, "VND");
    }

    private void tiktokHas(String status, long updateTime, TiktokModels.OrderLineItem... items) {
        when(tiktok.getOrders(eq(SHOP), eq(List.of(orderId)))).thenReturn(List.of(new TiktokModels.Order(orderId, status,
                "tt-buyer-7", 1_780_000_000L, updateTime, new TiktokModels.OrderPayment("VND", "0", "1077000"),
                List.of(items))));
    }

    private void webhook(String notificationId, String status, long updateTime) throws Exception {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("type", TiktokWebhookType.ORDER_STATUS_CHANGE);
        env.put("tts_notification_id", notificationId);
        env.put("shop_id", SHOP);
        env.put("timestamp", Instant.now().getEpochSecond());
        env.put("data", Map.of("order_id", orderId, "order_status", status, "is_on_hold_order", false,
                "update_time", updateTime));
        String body = TiktokModels.JSON.writeValueAsString(env);
        mvc.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", TiktokSigner.signWebhook("test-app", body, "test-secret"))
                        .content(body))
                .andExpect(status().isOk());
        inbox.drain(); // worker nền tắt trong test (T-29.4)
    }

    private Map<String, Object> order(String channel) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM customer_order WHERE channel_code = ? AND external_order_id = ?", channel, orderId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Map<String, Object> awaitStatus(String channel, String status) {
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            Map<String, Object> o = order(channel);
            return o != null && status.equals(o.get("status"));
        });
        return order(channel);
    }

    @Test
    void tiktokWebhookStoresOneOrderWithMergedLines() throws Exception {
        tiktokHas("AWAITING_SHIPMENT", 1_780_000_100L,
                line(HUB_SKU, "359000"), line(HUB_SKU, "359000"), line(HUB_SKU, "359000"));

        String notification = UUID.randomUUID().toString();
        webhook(notification, "AWAITING_SHIPMENT", 1_780_000_100L);
        webhook(notification, "AWAITING_SHIPMENT", 1_780_000_100L);
        webhook(UUID.randomUUID().toString(), "AWAITING_SHIPMENT", 1_780_000_100L);

        Map<String, Object> o = awaitStatus("TIKTOK", "AWAITING_SHIPMENT");
        await().pollDelay(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).until(() -> true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_order WHERE channel_code = 'TIKTOK' "
                + "AND external_order_id = ?", Integer.class, orderId)).isEqualTo(1);
        assertThat(o.get("buyer_external_id")).isEqualTo("tt-buyer-7");
        assertThat(((Number) o.get("total_amount")).longValue()).isEqualTo(1_077_000L);

        Map<String, Object> item = jdbc.queryForMap("SELECT * FROM customer_order_item WHERE order_id = ?", o.get("id"));
        assertThat(item.get("sku")).isEqualTo(HUB_SKU);
        assertThat(item.get("quantity")).isEqualTo(3);
        assertThat(item.get("product_id")).isNotNull();
        assertThat(events.stream(MarketplaceOrderEvents.Received.class)
                .filter(e -> e.externalOrderId().equals(orderId)).count()).isEqualTo(1);
    }

    @Test
    void tiktokStatusChangeUpdatesAndOlderWebhookIsIgnored() throws Exception {
        tiktokHas("AWAITING_SHIPMENT", 1_780_000_100L, line(HUB_SKU, "359000"));
        webhook(UUID.randomUUID().toString(), "AWAITING_SHIPMENT", 1_780_000_100L);
        awaitStatus("TIKTOK", "AWAITING_SHIPMENT");

        tiktokHas("CANCELLED", 1_780_000_200L, line(HUB_SKU, "359000"));
        webhook(UUID.randomUUID().toString(), "CANCELLED", 1_780_000_200L);
        awaitStatus("TIKTOK", "CANCELLED");
        assertThat(events.stream(MarketplaceOrderEvents.StatusChanged.class)
                .filter(e -> e.externalOrderId().equals(orderId))).singleElement()
                .satisfies(e -> assertThat(e.fromStatus()).isEqualTo("AWAITING_SHIPMENT"));

        // Sàn trả bản cũ hơn (webhook đến trễ, sai thứ tự) thì không ghi đè.
        tiktokHas("AWAITING_SHIPMENT", 1_780_000_150L, line(HUB_SKU, "359000"));
        webhook(UUID.randomUUID().toString(), "AWAITING_SHIPMENT", 1_780_000_150L);
        await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).until(() -> true);
        assertThat(order("TIKTOK").get("status")).isEqualTo("CANCELLED");
    }

    @Test
    void tiktokWebhookWithBadSignatureIsRejected() throws Exception {
        String body = "{\"type\":1,\"tts_notification_id\":\"x\",\"shop_id\":\"" + SHOP + "\",\"timestamp\":"
                + Instant.now().getEpochSecond() + ",\"data\":{\"order_id\":\"" + orderId + "\"}}";
        mvc.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", TiktokSigner.signWebhook("test-app", body, "wrong")).content(body))
                .andExpect(status().isUnauthorized());
        assertThat(order("TIKTOK")).isNull();
    }

    // ---------- Shopee ----------

    private JsonNode shopeePush() {
        return json.readTree("{\"code\":3,\"shop_id\":1,\"timestamp\":1,\"data\":{\"ordersn\":\"" + orderId
                + "\",\"status\":\"READY_TO_SHIP\",\"update_time\":1780000300}}");
    }

    private void shopeeHas(String status, long updateTime, String sku) {
        JsonNode detail = json.readTree("""
                {"order_list":[{"order_sn":"%s","order_status":"%s","create_time":1780000000,"update_time":%d,
                  "buyer_user_id":88001,"total_amount":718000,"currency":"VND",
                  "item_list":[{"item_id":1,"item_name":"CeraVe Cleanser","item_sku":"%s","model_sku":"",
                                "model_quantity_purchased":2,"model_original_price":359000,
                                "model_discounted_price":359000}]}]}
                """.formatted(orderId, status, updateTime, sku));
        when(shopeeApi.get(eq("/api/v2/order/get_order_detail"), anyMap())).thenReturn(detail);
    }

    @Test
    void shopeeOrderPushIsStoredOnceAndUnknownSkuKept() {
        shopeeHas("READY_TO_SHIP", 1_780_000_300L, "NOT-ON-HUB-01");

        assertThat(shopee.onOrderPush(shopeePush())).get().extracting(s -> s.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(shopee.onOrderPush(shopeePush())).get().extracting(s -> s.outcome()).isEqualTo(Outcome.UNCHANGED);

        Map<String, Object> o = order("SHOPEE");
        assertThat(o.get("status")).isEqualTo("READY_TO_SHIP");
        assertThat(o.get("buyer_external_id")).isEqualTo("88001");
        Map<String, Object> item = jdbc.queryForMap("SELECT * FROM customer_order_item WHERE order_id = ?", o.get("id"));
        assertThat(item.get("product_id")).isNull();
        assertThat(item.get("quantity")).isEqualTo(2);
        assertThat(((Number) item.get("line_total")).longValue()).isEqualTo(718_000L);
    }

    @Test
    void shopeeCancelUpdatesStatus() {
        shopeeHas("READY_TO_SHIP", 1_780_000_300L, HUB_SKU);
        shopee.onOrderPush(shopeePush());
        shopeeHas("CANCELLED", 1_780_000_400L, HUB_SKU);

        assertThat(shopee.onOrderPush(shopeePush())).get().extracting(s -> s.outcome()).isEqualTo(Outcome.UPDATED);
        assertThat(order("SHOPEE").get("status")).isEqualTo("CANCELLED");
    }
}
