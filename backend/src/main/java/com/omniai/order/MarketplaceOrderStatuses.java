package com.omniai.order;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Trạng thái đơn gốc của từng sàn mà hub đã biết (T-57.5, thay CHECK của V25 đã bỏ ở V38). Đơn có trạng thái lạ vẫn
 * được lưu nguyên văn: chỉ ghi cảnh báo để bổ sung danh sách, không làm mất đơn. Các luật dựa trên trạng thái
 * (huỷ → cộng lại tồn, admin xác nhận / huỷ) chỉ khớp tên đã biết, nên trạng thái lạ không kích hoạt luật nào.
 */
public final class MarketplaceOrderStatuses {

    /** Độ dài cột {@code customer_order.status} (V38). */
    public static final int MAX_LENGTH = 40;

    private static final Map<String, Set<String>> KNOWN = Map.of(
            // TikTok Shop docv2 Orders
            "TIKTOK", Set.of("UNPAID", "ON_HOLD", "AWAITING_SHIPMENT", "PARTIALLY_SHIPPING", "AWAITING_COLLECTION",
                    "IN_TRANSIT", "DELIVERED", "COMPLETED", "CANCELLED"),
            // Shopee v2.order
            "SHOPEE", Set.of("UNPAID", "READY_TO_SHIP", "PROCESSED", "RETRY_SHIP", "SHIPPED", "TO_CONFIRM_RECEIVE",
                    "IN_CANCEL", "CANCELLED", "TO_RETURN", "COMPLETED", "INVOICE_PENDING"));

    private MarketplaceOrderStatuses() {
    }

    /** Chuẩn hoá trạng thái sàn gửi: bỏ khoảng trắng, viết hoa, cắt ở {@link #MAX_LENGTH}. */
    public static String normalize(String status) {
        String s = status.strip().toUpperCase(Locale.ROOT);
        return s.length() > MAX_LENGTH ? s.substring(0, MAX_LENGTH) : s;
    }

    public static boolean isKnown(String channel, String status) {
        return KNOWN.getOrDefault(channel, Set.of()).contains(status);
    }
}
