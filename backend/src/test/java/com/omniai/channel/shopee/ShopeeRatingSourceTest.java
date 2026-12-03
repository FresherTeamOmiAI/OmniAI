package com.omniai.channel.shopee;

import com.omniai.rating.RatingSource.RatingItem;
import com.omniai.rating.RatingSource.RatingPage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** US-55 (T-55.3): đọc {@code v2.product.get_comment} (field theo bản đề xuất, chưa đối chiếu). */
class ShopeeRatingSourceTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ShopeeApiClient api = mock(ShopeeApiClient.class);
    private final ShopeeChannelProperties props = new ShopeeChannelProperties();
    private final ShopeeRatingSource source = new ShopeeRatingSource(api, props);

    @Test
    void readsCommentsAndNextCursor() {
        when(api.get(eq(ShopeeRatingSource.GET_COMMENT_PATH),
                eq(Map.of("item_id", "800000123", "cursor", "", "page_size", "50")))).thenReturn(json.readTree("""
                {"more": true, "next_cursor": "c-2", "item_comment_list": [
                  {"comment_id": 9001, "comment": "Thấm nhanh", "rating_star": 5, "buyer_username": "lan.ng",
                   "order_sn": "251203ABC", "item_id": 800000123, "model_id": 0, "create_time": 1764700000},
                  {"comment_id": 9000, "comment": "", "rating_star": 3, "create_time": 1764600000}
                ]}"""));

        RatingPage page = source.fetch("800000123", null, 50);

        assertThat(page.nextPageToken()).isEqualTo("c-2");
        assertThat(page.items()).containsExactly(
                new RatingItem("9001", null, "251203ABC", 5, "Thấm nhanh", "lan.ng", Instant.ofEpochSecond(1_764_700_000L)),
                new RatingItem("9000", null, null, 3, null, null, Instant.ofEpochSecond(1_764_600_000L)));
    }

    @Test
    void lastPageHasNoToken() {
        when(api.get(eq(ShopeeRatingSource.GET_COMMENT_PATH), eq(Map.of("item_id", "1", "cursor", "c-2",
                "page_size", "2")))).thenReturn(json.readTree("{\"more\": false, \"next_cursor\": \"c-3\"}"));

        RatingPage page = source.fetch("1", "c-2", 2);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextPageToken()).isNull();
        verify(api).get(eq(ShopeeRatingSource.GET_COMMENT_PATH), eq(Map.of("item_id", "1", "cursor", "c-2",
                "page_size", "2")));
    }

    @Test
    void readyFollowsShopeeSyncSwitch() {
        assertThat(source.ready()).isTrue();
        props.setSyncEnabled(false);
        assertThat(source.ready()).isFalse();
    }
}
