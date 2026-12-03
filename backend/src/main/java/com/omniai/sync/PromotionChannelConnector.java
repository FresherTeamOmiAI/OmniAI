package com.omniai.sync;

import java.util.Set;

/**
 * Gửi khuyến mãi từ hub ra 1 sàn (T-52.1, US-52). Mỗi sàn 1 bean. Kênh không có bean, hoặc loại khuyến mãi
 * {@link #supports} trả false, thì dòng đồng bộ thành UNSUPPORTED (không thử lại).
 * <p>
 * Ném {@link SyncException} {@code retryable=false} khi thử lại vô ích (sàn từ chối dữ liệu, chưa ủy quyền);
 * exception khác được coi là lỗi tạm thời và thử lại có backoff.
 */
public interface PromotionChannelConnector {

    /** Kết quả lần gửi: mã khuyến mãi phía sàn và các SKU phía sàn đang gắn vào nó. */
    record Pushed(String externalId, Set<String> skus) {
    }

    String channel();

    /** {@code VOUCHER} / {@code FLASH_SALE}: sàn có API cho loại này không. */
    boolean supports(String type);

    /** Lý do khi {@link #supports} false, hiện cho admin. */
    default String unsupportedReason(String type) {
        return channel() + " không có API cho khuyến mãi loại " + type;
    }

    /** false = chưa gửi được (vd. shop chưa ủy quyền): giữ PENDING, lượt sau thử lại. */
    default boolean ready() {
        return true;
    }

    /**
     * Tạo ({@code externalId == null}) hoặc sửa khuyến mãi đang bật trên sàn cho khớp {@code promotion}: thời gian, tên,
     * giá SKU; gỡ SKU có trong {@code pushedSkus} mà không còn trong khuyến mãi.
     */
    Pushed push(PromotionSnapshot promotion, String externalId, Set<String> pushedSkus);

    /** Tắt khuyến mãi trên sàn. Đã tắt / đã hết hạn / không còn trên sàn thì coi như xong, không ném lỗi. */
    void deactivate(String externalId);
}
