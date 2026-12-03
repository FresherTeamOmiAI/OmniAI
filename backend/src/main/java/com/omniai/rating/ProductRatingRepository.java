package com.omniai.rating;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ProductRatingRepository extends JpaRepository<ProductRating, Long> {

    /** Ghi 1 đánh giá; đã có (cùng kênh, mã đánh giá, sản phẩm hub) thì bỏ qua và trả 0. */
    @Modifying
    @Query(value = """
            INSERT INTO product_rating (product_id, channel_code, external_product_id, external_review_id,
                                        external_order_id, rating, content, buyer_name, channel_created_at, received_at)
            VALUES (:productId, :channel, :externalProductId, :externalReviewId, :externalOrderId, :rating, :content,
                    :buyerName, :createdAt, :now)
            ON CONFLICT (channel_code, external_review_id, product_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(Long productId, String channel, String externalProductId, String externalReviewId,
                       String externalOrderId, int rating, String content, String buyerName, Instant createdAt,
                       Instant now);

    /** Mã sản phẩm trên sàn của mọi sản phẩm hub đã đẩy lên kênh (TikTok lưu {@code <product_id>:<sku_id>}). */
    @Query(value = """
            SELECT DISTINCT split_part(external_id, ':', 1) FROM product_channel_sync
             WHERE channel_code = :channel AND external_id IS NOT NULL AND external_id <> ''
             ORDER BY 1
            """, nativeQuery = true)
    List<String> listedProducts(String channel);

    /** Sản phẩm hub ứng với đúng SKU trên sàn ({@code <product_id>:<sku_id>}, chỉ TikTok có). */
    @Query(value = """
            SELECT product_id FROM product_channel_sync WHERE channel_code = :channel AND external_id = :externalId
            """, nativeQuery = true)
    List<Long> findBySku(String channel, String externalId);

    /** Mọi sản phẩm hub ứng với 1 sản phẩm sàn. */
    @Query(value = """
            SELECT DISTINCT product_id FROM product_channel_sync
             WHERE channel_code = :channel AND split_part(external_id, ':', 1) = :externalProductId
            """, nativeQuery = true)
    List<Long> findByProduct(String channel, String externalProductId);

    /** Đánh giá mới nhất đã lưu của 1 sản phẩm sàn: job đọc tới mốc này thì dừng. */
    @Query(value = """
            SELECT max(channel_created_at) FROM product_rating
             WHERE channel_code = :channel AND external_product_id = :externalProductId
            """, nativeQuery = true)
    Optional<Instant> watermark(String channel, String externalProductId);

    @Query("""
            SELECT r FROM ProductRating r
             WHERE r.productId = :productId AND (:channel IS NULL OR r.channelCode = :channel)
            """)
    Page<ProductRating> findForProduct(Long productId, String channel, Pageable pageable);

    /** Số đánh giá và điểm trung bình theo kênh của 1 sản phẩm hub. */
    @Query("""
            SELECT new com.omniai.rating.RatingSummary(r.channelCode, COUNT(r), AVG(r.rating))
              FROM ProductRating r WHERE r.productId = :productId
             GROUP BY r.channelCode ORDER BY r.channelCode
            """)
    List<RatingSummary> summarize(Long productId);
}
