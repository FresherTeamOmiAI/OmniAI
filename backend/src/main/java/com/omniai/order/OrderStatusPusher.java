package com.omniai.order;

/**
 * Đẩy quyết định của admin về đơn sàn ra đúng sàn (US-53). Mỗi kênh 1 bean, do module channel cài: TikTok Shop
 * (TuTM, T-53.2), Shopee (ChienPX, T-53.3). Chưa có bean cho kênh thì admin không xác nhận / huỷ được đơn kênh đó
 * (503 {@code channel_not_supported}). Ném exception khi sàn từ chối hoặc lỗi; hub khi đó không đổi gì.
 */
public interface OrderStatusPusher {

    /** {@code SHOPEE} hoặc {@code TIKTOK}. */
    String channel();

    /**
     * Shop xác nhận sẽ giao đơn (Shopee {@code v2.logistics.ship_order}, TikTok Ship Package).
     *
     * @return trạng thái mới của đơn theo sàn, vd. Shopee {@code PROCESSED}, TikTok {@code AWAITING_COLLECTION}
     */
    String confirm(String externalOrderId);

    /**
     * Shop huỷ đơn (Shopee {@code v2.order.cancel_order}, TikTok Cancel Order).
     *
     * @param reason mã lý do: {@code OUT_OF_STOCK}, {@code CUSTOMER_REQUEST}, {@code UNDELIVERABLE_AREA}
     */
    void cancel(String externalOrderId, String reason);
}
