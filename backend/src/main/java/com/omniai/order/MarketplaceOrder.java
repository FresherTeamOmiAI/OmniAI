package com.omniai.order;

import java.time.Instant;
import java.util.List;

/**
 * Đơn sàn đã đọc từ API chi tiết đơn của sàn (TikTok Get Order Detail, Shopee get_order_detail), trước khi lưu
 * (T-51.3, US-51). Connector từng kênh chuyển DTO của sàn về dạng này; {@link MarketplaceOrderService} lưu.
 *
 * @param channel         SHOPEE hoặc TIKTOK
 * @param buyerExternalId TikTok {@code user_id}, Shopee {@code buyer_user_id}; null nếu sàn không trả
 * @param status          trạng thái gốc của sàn
 * @param totalAmount     VND khách trả
 * @param createdAt       {@code create_time} của sàn
 * @param updatedAt       {@code update_time} của sàn, dùng để bỏ qua webhook cũ
 */
public record MarketplaceOrder(String channel, String externalOrderId, String buyerExternalId, String status,
                               long totalAmount, Instant createdAt, Instant updatedAt, List<Line> lines) {

    /** 1 SKU trong đơn; sàn tách theo đơn vị (TikTok) thì connector đã gộp lại theo SKU. */
    public record Line(String sku, String productName, long unitPrice, int quantity) {
    }

    public MarketplaceOrder {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
