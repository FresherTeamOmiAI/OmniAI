package com.omniai.identity.match;

import com.omniai.common.ChannelType;

import java.util.Set;

/**
 * Những gì hub biết về 1 danh tính kênh, dùng để so 2 danh tính (US-37). Trường nào không có thì để null / rỗng:
 * thiếu dữ liệu không được tính là khác nhau.
 *
 * @param name     tên hiển thị hoặc tên người nhận, giữ nguyên như kênh trả (có dấu, không dấu, viết hoa đều được)
 * @param phone    SĐT đầy đủ (WEB) hoặc đã che như sàn trả, vd. {@code *******456}
 * @param email    chỉ WEB có
 * @param province tỉnh / thành nhận hàng, viết kiểu nào cũng được ("TP.HCM", "Ho Chi Minh")
 * @param district quận / huyện nhận hàng
 * @param skus     SKU khách đã mua trên kênh đó
 */
public record IdentityProfile(ChannelType channel, String name, String phone, String email, String province,
                              String district, Set<String> skus) {

    public IdentityProfile {
        skus = skus == null ? Set.of() : Set.copyOf(skus);
    }
}
