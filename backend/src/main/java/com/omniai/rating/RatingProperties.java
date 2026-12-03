package com.omniai.rating;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình {@code omniai.rating.*} (US-55, T-55.3).
 *
 * @param enabled      tắt thì job không tự chạy (test gọi {@link ProductRatingService#syncAll()} bằng tay)
 * @param pollIntervalMs khoảng nghỉ giữa 2 lượt đọc đánh giá từ các sàn (mặc định 5 phút)
 * @param pageSize     số đánh giá xin mỗi trang
 * @param maxPages     số trang tối đa đọc cho 1 sản phẩm mỗi lượt (lần đầu đọc sản phẩm nhiều đánh giá)
 */
@ConfigurationProperties(prefix = "omniai.rating")
public record RatingProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("300000") long pollIntervalMs,
        @DefaultValue("50") int pageSize,
        @DefaultValue("20") int maxPages) {

    public RatingProperties {
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("omniai.rating.page-size phải trong 1..100: " + pageSize);
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("omniai.rating.max-pages phải >= 1: " + maxPages);
        }
    }
}
