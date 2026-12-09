package com.omniai.channel.shopee;

import com.omniai.sync.ProductReviewService;
import com.omniai.sync.ProductReviewService.Reason;
import com.omniai.sync.ProductReviewService.ReviewUpdate;
import com.omniai.sync.ReviewStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** US-54 (T-54.3): push vi phạm sản phẩm Shopee (code chưa đối chiếu) → trạng thái hub. */
class ShopeeReviewConnectorTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ShopeeApiClient api = mock(ShopeeApiClient.class);
    private final ProductReviewService reviews = mock(ProductReviewService.class);
    private final ShopeeReviewConnector connector = new ShopeeReviewConnector(api, reviews);

    private JsonNode push(String data) {
        return json.readTree("{\"data\": " + data + ", \"shop_id\": 100001, \"code\": 16, \"timestamp\": 1764700000}");
    }

    private ReviewUpdate captured() {
        ArgumentCaptor<ReviewUpdate> captor = ArgumentCaptor.forClass(ReviewUpdate.class);
        verify(reviews).apply(captor.capture());
        return captor.getValue();
    }

    @Test
    void bannedItemKeepsViolationReasons() {
        JsonNode p = push("""
                {"item_id": 800000123, "item_status": "BANNED", "update_time": 1764700050,
                 "item_status_details": [
                   {"violation_type": "PROHIBITED", "violation_reason": "Từ ngữ y khoa", "suggestion": "Bỏ từ điều trị"},
                   {"violation_type": "EMPTY"}
                 ]}""");
        assertThat(ShopeeReviewConnector.isViolationPush(p)).isTrue();

        connector.onViolationPush(p);

        ReviewUpdate u = captured();
        assertThat(u.channel()).isEqualTo("SHOPEE");
        assertThat(u.externalProductId()).isEqualTo("800000123");
        assertThat(u.status()).isEqualTo(ReviewStatus.BANNED);
        assertThat(u.channelUpdatedAt()).isEqualTo(Instant.ofEpochSecond(1_764_700_050L));
        assertThat(u.reasons()).containsExactly(new Reason("PROHIBITED", "Từ ngữ y khoa", "Bỏ từ điều trị"));
        verify(api, never()).get(anyString(), anyMap());
    }

    @Test
    void missingStatusIsReadFromItemBaseInfo() {
        when(api.get(eq(ShopeeReviewConnector.ITEM_BASE_INFO_PATH), eq(Map.of("item_id_list", "800000124"))))
                .thenReturn(json.readTree("{\"item_list\": [{\"item_id\": 800000124, \"item_status\": \"NORMAL\"}]}"));

        connector.onViolationPush(push("{\"item_id\": 800000124}"));

        ReviewUpdate u = captured();
        assertThat(u.status()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(u.reasons()).isEmpty();
        assertThat(u.channelUpdatedAt()).isEqualTo(Instant.ofEpochSecond(1_764_700_000L)); // timestamp của push
    }

    @Test
    void sellerStatusesAndBadPushesAreIgnored() {
        assertThat(ShopeeReviewConnector.map("UNLIST")).isNull();
        assertThat(ShopeeReviewConnector.map("SELLER_DELETE")).isNull();
        assertThat(ShopeeReviewConnector.map("SHOPEE_DELETE")).isEqualTo(ReviewStatus.BANNED);
        assertThat(ShopeeReviewConnector.map("REVIEWING")).isEqualTo(ReviewStatus.REVIEWING);

        assertThat(connector.onViolationPush(push("{\"item_id\": 1, \"item_status\": \"UNLIST\"}"))).isEmpty();
        assertThat(connector.onViolationPush(push("{\"item_status\": \"BANNED\"}"))).isEmpty();
        verify(reviews, never()).apply(any());
        assertThat(ShopeeReviewConnector.isViolationPush(json.readTree("{\"code\": 3}"))).isFalse();
    }
}
