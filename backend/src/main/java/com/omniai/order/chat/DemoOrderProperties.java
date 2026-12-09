package com.omniai.order.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lên đơn thay khách trong chat sàn (T-59.4, {@code omniai.demo-order.*}). Phí ship và số ngày giao là số giả định cho
 * simulator: sàn thật tự tính theo địa chỉ và đơn vị vận chuyển, và không có API cho shop tạo đơn thay người mua
 * (decisions #110).
 *
 * @param enabled       tắt thì bot chỉ hướng dẫn khách tự đặt
 * @param shippingFee   phí ship (VND) khi đơn chưa tới ngưỡng miễn phí
 * @param freeShipFrom  tiền hàng sau giảm giá từ mức này thì miễn phí ship
 * @param tiktokDays    số ngày giao dự kiến trên TikTok Shop
 * @param shopeeDays    số ngày giao dự kiến trên Shopee
 */
@ConfigurationProperties(prefix = "omniai.demo-order")
public record DemoOrderProperties(Boolean enabled, Long shippingFee, Long freeShipFrom, Integer tiktokDays,
                                  Integer shopeeDays) {

    public DemoOrderProperties {
        enabled = enabled == null || enabled;
        shippingFee = shippingFee == null ? 30_000L : shippingFee;
        freeShipFrom = freeShipFrom == null ? 300_000L : freeShipFrom;
        tiktokDays = tiktokDays == null ? 3 : tiktokDays;
        shopeeDays = shopeeDays == null ? 4 : shopeeDays;
    }
}
