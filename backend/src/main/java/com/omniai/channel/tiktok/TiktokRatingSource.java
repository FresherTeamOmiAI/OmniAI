package com.omniai.channel.tiktok;

import com.omniai.rating.RatingSource;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Đánh giá sản phẩm TikTok Shop (US-55, T-55.3). Owner: LucVT. TikTok Shop <b>không có API đánh giá cho seller</b>
 * (docs/channel-api/tiktok.md), nên đây là API riêng của simulator ({@code GET /product/202309/reviews}, T-55.2), không
 * dùng được với sàn thật. Chưa uỷ quyền shop thì không đọc.
 */
@Component
public class TiktokRatingSource implements RatingSource {

    private final TiktokShopClient client;
    private final TiktokTokenManager tokens;

    public TiktokRatingSource(TiktokShopClient client, TiktokTokenManager tokens) {
        this.client = client;
        this.tokens = tokens;
    }

    @Override
    public String channel() {
        return "TIKTOK";
    }

    @Override
    public boolean ready() {
        return tokens.activeShopId().isPresent();
    }

    @Override
    public RatingPage fetch(String externalProductId, String pageToken, int pageSize) {
        String shopId = tokens.activeShopId()
                .orElseThrow(() -> new IllegalStateException("TikTok: chưa có shop được uỷ quyền"));
        TiktokModels.ReviewList page = client.listReviews(shopId, externalProductId, pageToken, pageSize);
        if (page == null || page.reviews() == null) {
            return new RatingPage(List.of(), null);
        }
        List<RatingItem> items = page.reviews().stream()
                .map(r -> new RatingItem(r.reviewId(), r.skuId(), r.orderId(), r.rating(), r.content(),
                        r.buyerNickname(), r.createTime() > 0 ? Instant.ofEpochSecond(r.createTime()) : null))
                .toList();
        return new RatingPage(items, page.nextPageToken());
    }
}
