package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.Order;
import com.omniai.channel.tiktok.TiktokModels.OrderLineItem;
import com.omniai.channel.tiktok.TiktokModels.OrderStatusChangeEvent;
import com.omniai.channel.tiktok.TiktokModels.WebhookEnvelope;
import com.omniai.order.MarketplaceOrder;
import com.omniai.order.MarketplaceOrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Đơn TikTok Shop về hub (T-51.3, US-51). Webhook ORDER_STATUS_CHANGE chỉ có order_id và trạng thái, nên hub gọi
 * Get Order Detail lấy đơn đầy đủ rồi lưu qua {@link MarketplaceOrderService}. Chữ ký webhook và trả 200 trước khi xử
 * lý đã làm ở {@link TiktokWebhookController}. Owner: TuTM.
 */
@Component
public class TiktokOrderConnector {

    private static final Logger log = LoggerFactory.getLogger(TiktokOrderConnector.class);
    static final String CHANNEL = "TIKTOK";

    private final TiktokShopClient client;
    private final MarketplaceOrderService orders;

    public TiktokOrderConnector(TiktokShopClient client, MarketplaceOrderService orders) {
        this.client = client;
        this.orders = orders;
    }

    public Optional<MarketplaceOrderService.Saved> onStatusChange(WebhookEnvelope envelope) {
        OrderStatusChangeEvent event = TiktokModels.JSON.treeToValue(envelope.data(), OrderStatusChangeEvent.class);
        if (event == null || event.orderId() == null || event.orderId().isBlank()) {
            log.warn("TikTok: ORDER_STATUS_CHANGE {} thiếu order_id", envelope.ttsNotificationId());
            return Optional.empty();
        }
        List<Order> found = client.getOrders(envelope.shopId(), List.of(event.orderId()));
        if (found.isEmpty()) {
            log.warn("TikTok: Get Order Detail không thấy đơn {}", event.orderId());
            return Optional.empty();
        }
        MarketplaceOrder order = toMarketplace(found.getFirst());
        try {
            return Optional.of(orders.save(order));
        } catch (DataIntegrityViolationException e) {
            // 2 webhook của cùng đơn xử lý đồng thời: luồng kia vừa tạo đơn. Lần này đi nhánh cập nhật.
            log.info("TikTok: đơn {} vừa được lưu ở luồng khác, ghi lại", event.orderId());
            return Optional.of(orders.save(order));
        }
    }

    /** Gộp line item theo SKU (TikTok tách mỗi đơn vị hàng thành 1 dòng). SKU lấy {@code seller_sku} = SKU hub. */
    static MarketplaceOrder toMarketplace(Order o) {
        Map<String, MarketplaceOrder.Line> merged = new LinkedHashMap<>();
        for (OrderLineItem item : o.lineItems() == null ? List.<OrderLineItem>of() : o.lineItems()) {
            String sku = item.sellerSku() != null && !item.sellerSku().isBlank() ? item.sellerSku() : "TT-" + item.skuId();
            long price = amount(item.salePrice());
            merged.merge(sku, new MarketplaceOrder.Line(sku, item.productName(), price, 1),
                    (a, b) -> new MarketplaceOrder.Line(sku, a.productName(), a.unitPrice(), a.quantity() + 1));
        }
        long total = o.payment() == null ? 0 : amount(o.payment().totalAmount());
        return new MarketplaceOrder(CHANNEL, o.id(), o.userId(), o.status(), total,
                o.createTime() > 0 ? Instant.ofEpochSecond(o.createTime()) : null,
                o.updateTime() > 0 ? Instant.ofEpochSecond(o.updateTime()) : null,
                List.copyOf(merged.values()), recipient(o.recipientAddress()));
    }

    /**
     * Người nhận (T-37.3). Model hiện chỉ có {@code full_address} ("..., quận, tỉnh"); TikTok thật còn có
     * {@code district_info[]} theo cấp, chưa đọc (simulator chưa trả).
     */
    static MarketplaceOrder.Recipient recipient(TiktokModels.RecipientAddress a) {
        return a == null ? null : MarketplaceOrder.Recipient.of(a.name(), a.phoneNumber(), null, null, a.fullAddress());
    }

    /** Tiền của TikTok là chuỗi số; VND không có phần lẻ. */
    static long amount(String s) {
        if (s == null || s.isBlank()) {
            return 0;
        }
        return new java.math.BigDecimal(s.trim()).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
    }
}
