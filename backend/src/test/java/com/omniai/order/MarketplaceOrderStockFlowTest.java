package com.omniai.order;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-51.4 nối với T-51.3: đơn sàn về hub thì trừ tồn, sàn gửi lại không trừ thêm, huỷ thì cộng lại đúng 1 lần, đơn về
 * ở trạng thái huỷ thì không trừ. Đi qua {@link MarketplaceOrderService} thật (cùng đường với webhook / push).
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
@Transactional
class MarketplaceOrderStockFlowTest {

    private static final String SKU = "CERA-CLE-01";

    @Autowired
    MarketplaceOrderService orders;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    CustomerOrderRepository orderRepo;
    @MockitoBean
    BrainClient brainClient;

    private String orderSn;

    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE product SET stock = 20 WHERE sku = ?", SKU);
        orderSn = "FLOW-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private MarketplaceOrder order(String channel, String status, long updatedAt, MarketplaceOrder.Line... lines) {
        return new MarketplaceOrder(channel, orderSn, "buyer-1", status, 500_000, Instant.ofEpochSecond(1_780_000_000L),
                Instant.ofEpochSecond(updatedAt), List.of(lines));
    }

    private static MarketplaceOrder.Line line(String sku, int qty) {
        return new MarketplaceOrder.Line(sku, "Sữa rửa mặt", 250_000, qty);
    }

    private String statusOf(String channel) {
        return orderRepo.findByChannelCodeAndExternalOrderId(channel, orderSn).orElseThrow().getStatus();
    }

    private int stock() {
        return jdbc.queryForObject("SELECT stock FROM product WHERE sku = ?", Integer.class, SKU);
    }

    @Test
    void newOrderDeductsOnceAndCancelRestoresOnce() {
        orders.save(order("SHOPEE", "READY_TO_SHIP", 100, line(SKU, 2), line("KHONG-CO-01", 1)));
        assertThat(stock()).isEqualTo(18);

        // Sàn gửi lại cùng trạng thái / trạng thái mới không phải huỷ: không trừ thêm
        orders.save(order("SHOPEE", "READY_TO_SHIP", 100, line(SKU, 2)));
        orders.save(order("SHOPEE", "SHIPPED", 200, line(SKU, 2)));
        assertThat(stock()).isEqualTo(18);

        orders.save(order("SHOPEE", "CANCELLED", 300, line(SKU, 2)));
        assertThat(stock()).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT status FROM stock_order WHERE external_order_id = ?", String.class, orderSn))
                .isEqualTo("RESTORED");

        // Webhook huỷ đến lại (STALE / UNCHANGED): không cộng thêm
        orders.save(order("SHOPEE", "CANCELLED", 300, line(SKU, 2)));
        assertThat(stock()).isEqualTo(20);
    }

    @Test
    void orderArrivingAlreadyCancelledIsNotDeducted() {
        orders.save(order("TIKTOK", "CANCELLED", 100, line(SKU, 3)));
        assertThat(stock()).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_order WHERE external_order_id = ?", Integer.class,
                orderSn)).isZero();
    }

    @Test
    void unpaidTiktokOrderReservesStockLikeTheMarketplace() {
        orders.save(order("TIKTOK", "UNPAID", 100, line(SKU, 1)));
        assertThat(stock()).isEqualTo(19);
        orders.save(order("TIKTOK", "AWAITING_SHIPMENT", 200, line(SKU, 1)));
        assertThat(stock()).isEqualTo(19);
    }

    @Test
    void unknownStatusIsStillSavedAndTriggersNoStockRule() {
        // T-57.5: sàn thêm trạng thái mới thì đơn vẫn về hub (V38 đã bỏ CHECK), không trừ / cộng tồn sai.
        orders.save(order("TIKTOK", "AWAITING_SHIPMENT", 100, line(SKU, 1)));
        assertThat(stock()).isEqualTo(19);

        MarketplaceOrderService.Saved saved = orders.save(order("TIKTOK", " partially_delivered_new_step ", 200, line(SKU, 1)));
        assertThat(saved.outcome()).isEqualTo(MarketplaceOrderService.Outcome.UPDATED);
        assertThat(statusOf("TIKTOK")).isEqualTo("PARTIALLY_DELIVERED_NEW_STEP");
        assertThat(stock()).isEqualTo(19);

        // Trạng thái dài hơn cột thì cắt ở 40, không lỗi
        orders.save(order("TIKTOK", "X".repeat(60), 300, line(SKU, 1)));
        assertThat(statusOf("TIKTOK")).hasSize(MarketplaceOrderStatuses.MAX_LENGTH);

        // Đơn mới về đã ở trạng thái lạ: vẫn lưu
        orderSn = "FLOW-NEW-" + UUID.randomUUID().toString().substring(0, 8);
        orders.save(order("SHOPEE", "AWAITING_PICKUP", 100, line(SKU, 1)));
        assertThat(statusOf("SHOPEE")).isEqualTo("AWAITING_PICKUP");
    }
}
