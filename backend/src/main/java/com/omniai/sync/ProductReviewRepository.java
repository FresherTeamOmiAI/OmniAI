package com.omniai.sync;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ProductReviewRepository extends JpaRepository<ProductReviewState, ProductReviewState.Key> {

    List<ProductReviewState> findByIdProductIdIn(Collection<Long> productIds);

    /**
     * Ghi trạng thái mới, nguyên tử. Dòng đã có mà {@code channel_updated_at} mới hơn event này (event đến muộn) thì
     * không ghi: trả 0. Hai event cùng sản phẩm đến cùng lúc không đụng khoá chính nhờ ON CONFLICT.
     */
    @Modifying
    @Query(value = """
            INSERT INTO product_channel_review
                (product_id, channel_code, status, channel_status, reasons, channel_updated_at, updated_at)
            VALUES (:productId, :channel, :status, :channelStatus, :reasons, :channelUpdatedAt, :now)
            ON CONFLICT (product_id, channel_code) DO UPDATE
               SET status = EXCLUDED.status, channel_status = EXCLUDED.channel_status, reasons = EXCLUDED.reasons,
                   channel_updated_at = EXCLUDED.channel_updated_at, updated_at = EXCLUDED.updated_at
             WHERE product_channel_review.channel_updated_at <= EXCLUDED.channel_updated_at
            """, nativeQuery = true)
    int upsertIfNewer(Long productId, String channel, String status, String channelStatus, String reasons,
                      Instant channelUpdatedAt, Instant now);

    /**
     * Sản phẩm hub ứng với mã sản phẩm trên sàn. Mã lưu ở product_channel_sync.external_id: Shopee là item_id, TikTok là
     * {@code <product_id>:<sku_id>} nên so phần trước dấu hai chấm.
     */
    @Query(value = """
            SELECT DISTINCT product_id FROM product_channel_sync
             WHERE channel_code = :channel AND split_part(external_id, ':', 1) = :externalProductId
            """, nativeQuery = true)
    List<Long> findProductIds(String channel, String externalProductId);
}
