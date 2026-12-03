package com.omniai.sync;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * Khuyến mãi cần có trên 1 sàn (T-52.1, US-52), chụp lúc gửi. {@link #live()} = bật và chưa hết hạn; false thì
 * connector tắt khuyến mãi trên sàn.
 *
 * @param type  {@code VOUCHER} hoặc {@code FLASH_SALE}
 * @param items flash sale: giá sale theo SKU, kèm mã sản phẩm phía sàn ({@code listingId}, null nếu SKU chưa lên sàn)
 */
public record PromotionSnapshot(Long promotionId, String channel, String type, String name, String voucherCode,
                                Long discountAmount, Long minOrderAmount, Instant startsAt, Instant endsAt,
                                boolean live, List<Item> items) {

    public record Item(Long productId, String sku, long salePrice, String listingId) {
    }

    public PromotionSnapshot {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /** SHA-256 của nội dung cần có trên sàn: giống nhau thì không gửi lại. */
    public String hash() {
        StringBuilder sb = new StringBuilder();
        sb.append(channel).append('|').append(type).append('|').append(name).append('|').append(voucherCode).append('|')
                .append(discountAmount).append('|').append(minOrderAmount).append('|').append(startsAt).append('|')
                .append(endsAt).append('|').append(live);
        for (Item i : items) {
            sb.append('|').append(i.productId()).append(':').append(i.salePrice()).append(':').append(i.listingId());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Khuyến mãi đã bị xoá trên hub: chỉ còn việc tắt trên sàn. */
    public static PromotionSnapshot deleted(Long promotionId, String channel) {
        return new PromotionSnapshot(promotionId, channel, null, null, null, null, null, null, null, false, List.of());
    }
}
