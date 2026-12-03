package com.omniai.channel.tiktok;

import com.omniai.rating.RatingSource.RatingItem;
import com.omniai.rating.RatingSource.RatingPage;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** US-55 (T-55.3): đánh giá TikTok qua API riêng của simulator (TikTok không có API này cho seller). */
class TiktokRatingSourceTest {

    private final TiktokShopClient client = mock(TiktokShopClient.class);
    private final TiktokTokenManager tokens = mock(TiktokTokenManager.class);
    private final TiktokRatingSource source = new TiktokRatingSource(client, tokens);

    @Test
    void readsReviewsWithSkuAndPageToken() throws Exception {
        when(tokens.activeShopId()).thenReturn(Optional.of("7494"));
        TiktokModels.ReviewList list = TiktokModels.JSON.readValue("""
                {"reviews": [
                  {"review_id": "r-1", "product_id": "1729", "sku_id": "SKU-1", "order_id": "5761", "rating": 4,
                   "content": "Ổn", "buyer_nickname": "mai***", "create_time": 1764700000},
                  {"review_id": "r-0", "product_id": "1729", "rating": 5, "create_time": 0}
                ], "next_page_token": "p2"}""", TiktokModels.ReviewList.class);
        when(client.listReviews("7494", "1729", null, 20)).thenReturn(list);

        RatingPage page = source.fetch("1729", null, 20);

        assertThat(page.nextPageToken()).isEqualTo("p2");
        assertThat(page.items()).containsExactly(
                new RatingItem("r-1", "SKU-1", "5761", 4, "Ổn", "mai***", Instant.ofEpochSecond(1_764_700_000L)),
                new RatingItem("r-0", null, null, 5, null, null, null));
    }

    @Test
    void emptyTokenMeansLastPage() throws Exception {
        when(tokens.activeShopId()).thenReturn(Optional.of("7494"));
        when(client.listReviews("7494", "1729", "p2", 20)).thenReturn(
                TiktokModels.JSON.readValue("{\"reviews\": [], \"next_page_token\": \"\"}", TiktokModels.ReviewList.class));

        assertThat(source.fetch("1729", "p2", 20).nextPageToken()).isNull();
    }

    @Test
    void notReadyWithoutAuthorizedShop() {
        when(tokens.activeShopId()).thenReturn(Optional.empty());
        assertThat(source.ready()).isFalse();
        assertThatThrownBy(() -> source.fetch("1729", null, 20)).isInstanceOf(IllegalStateException.class);
    }
}
