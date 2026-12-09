package com.omniai.rating;

import java.time.Instant;
import java.util.List;

/**
 * Nguồn đánh giá của 1 sàn (US-55). Module channel cài: {@code channel.shopee.ShopeeRatingSource},
 * {@code channel.tiktok.TiktokRatingSource}. Hợp đồng chung: mỗi trang trả đánh giá <b>mới trước</b>, để job dừng khi
 * gặp đánh giá cũ hơn mốc đã đọc (thứ tự này chưa đối chiếu với Shopee thật, simulator phải theo).
 */
public interface RatingSource {

    /** Mã sales_channel: SHOPEE, TIKTOK. */
    String channel();

    /** false khi kênh chưa dùng được (chưa uỷ quyền shop, đang tắt): job bỏ qua kênh này ở lượt hiện tại. */
    boolean ready();

    /**
     * 1 trang đánh giá của 1 sản phẩm trên sàn. Sàn lỗi thì ném exception, job thử lại ở lượt sau.
     *
     * @param pageToken null cho trang đầu
     */
    RatingPage fetch(String externalProductId, String pageToken, int pageSize);

    /**
     * @param externalSkuId mã SKU trên sàn nếu sàn trả (TikTok sku_id), để gắn đúng SKU hub; null thì gắn mọi SKU hub
     *                      của sản phẩm sàn đó
     * @param buyerName     tên người mua như sàn trả; hub chỉ lưu dạng đã che
     */
    record RatingItem(String externalReviewId, String externalSkuId, String externalOrderId, int rating,
                      String content, String buyerName, Instant createdAt) {
    }

    /** @param nextPageToken null khi hết trang */
    record RatingPage(List<RatingItem> items, String nextPageToken) {
        public RatingPage {
            items = items == null ? List.of() : List.copyOf(items);
            nextPageToken = nextPageToken == null || nextPageToken.isBlank() ? null : nextPageToken;
        }
    }
}
