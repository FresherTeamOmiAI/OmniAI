package com.omniai.sync;

import java.time.Instant;
import java.util.List;

/** Trạng thái duyệt của 1 sản phẩm trên 1 sàn, cho admin (US-54, T-54.3). */
public record ReviewView(
        Long productId,
        String channel,
        ReviewStatus status,
        String channelStatus,
        List<ProductReviewService.Reason> reasons,
        Instant channelUpdatedAt,
        Instant updatedAt) {
}
