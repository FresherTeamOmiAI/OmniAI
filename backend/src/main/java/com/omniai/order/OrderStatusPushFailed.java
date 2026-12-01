package com.omniai.order;

/**
 * Sàn từ chối hoặc lỗi khi hub đẩy xác nhận / huỷ đơn (US-53). {@link OrderStatusPusher} ném lỗi này (hoặc bọc lỗi
 * của client sàn) để admin thấy 502 kèm lý do; hub không đổi trạng thái, không cộng tồn.
 */
public class OrderStatusPushFailed extends RuntimeException {

    public OrderStatusPushFailed(String message, Throwable cause) {
        super(message, cause);
    }
}
