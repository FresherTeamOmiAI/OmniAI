package com.omniai.order;

import java.util.List;

/**
 * Sự kiện đơn sàn (T-51.3), phát trong transaction lưu đơn. Nghe bằng {@code @TransactionalEventListener} để chỉ
 * chạy khi đơn đã commit. T-51.4 (trừ tồn hub rồi đẩy tồn mới ra các kênh) nghe {@link Received} và
 * {@link StatusChanged} (huỷ thì trả tồn).
 */
public final class MarketplaceOrderEvents {

    private MarketplaceOrderEvents() {
    }

    /** Dòng đơn đã gắn sản phẩm hub ({@code productId} null nếu SKU sàn không có trên hub). */
    public record Line(Long productId, String sku, int quantity) {
    }

    /** Đơn sàn mới về hub. */
    public record Received(long orderId, String channel, String externalOrderId, String status, List<Line> lines) {
    }

    /** Đơn sàn đã có đổi trạng thái (vd. AWAITING_SHIPMENT → CANCELLED). */
    public record StatusChanged(long orderId, String channel, String externalOrderId, String fromStatus, String toStatus,
                                List<Line> lines) {
    }
}
