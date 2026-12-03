package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.ProductDetail;
import com.omniai.channel.tiktok.TiktokModels.WebhookEnvelope;
import com.omniai.sync.ProductReviewService;
import com.omniai.sync.ProductReviewService.Reason;
import com.omniai.sync.ProductReviewService.ReviewUpdate;
import com.omniai.sync.ReviewStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** US-54 (T-54.3): webhook PRODUCT_AUDIT_STATUS_CHANGE → Get Product → trạng thái hub. */
class TiktokReviewConnectorTest {

    private final TiktokShopClient client = mock(TiktokShopClient.class);
    private final ProductReviewService reviews = mock(ProductReviewService.class);
    private final TiktokReviewConnector connector = new TiktokReviewConnector(client, reviews);

    private static WebhookEnvelope envelope(String data) {
        return new WebhookEnvelope(TiktokWebhookType.PRODUCT_AUDIT_STATUS_CHANGE, "n-1", "shop-1", 1_764_700_000L,
                TiktokModels.JSON.readTree(data));
    }

    private static ProductDetail detail(String json) {
        return TiktokModels.JSON.readValue(json, ProductDetail.class);
    }

    @Test
    void failedAuditReadsReasonsFromGetProduct() {
        when(client.getProduct("shop-1", "1729")).thenReturn(detail("""
                {"id": "1729", "status": "FAILED", "update_time": 1764700100,
                 "audit": {"status": "FAILED"},
                 "audit_failed_reasons": [
                   {"listing_platform": "TIKTOK_SHOP", "position": "description",
                    "reasons": ["Mô tả chứa số điện thoại", "Có link ngoài"],
                    "suggestions": ["Xoá số điện thoại"]},
                   {"listing_platform": "TOKOPEDIA", "position": "title", "reasons": ["khác sàn"]}
                 ]}"""));

        connector.onAuditChange(envelope("{\"product_id\": \"1729\", \"status\": \"FAILED\", \"update_time\": 1}"));

        ArgumentCaptor<ReviewUpdate> captor = ArgumentCaptor.forClass(ReviewUpdate.class);
        verify(reviews).apply(captor.capture());
        ReviewUpdate u = captor.getValue();
        assertThat(u.channel()).isEqualTo("TIKTOK");
        assertThat(u.externalProductId()).isEqualTo("1729");
        assertThat(u.status()).isEqualTo(ReviewStatus.REJECTED);
        assertThat(u.channelStatus()).isEqualTo("FAILED");
        // update_time của Get Product được ưu tiên hơn của webhook.
        assertThat(u.channelUpdatedAt()).isEqualTo(Instant.ofEpochSecond(1_764_700_100L));
        assertThat(u.reasons()).containsExactly(
                new Reason("description", "Mô tả chứa số điện thoại", "Xoá số điện thoại"),
                new Reason("description", "Có link ngoài", null));
    }

    @Test
    void mapsAuditAndPlatformStatus() {
        assertThat(map("{\"audit\": {\"status\": \"AUDITING\"}}")).isEqualTo(ReviewStatus.REVIEWING);
        assertThat(map("{\"audit\": {\"status\": \"APPROVED\"}}")).isEqualTo(ReviewStatus.APPROVED);
        assertThat(map("{\"audit\": {\"status\": \"PRE_APPROVED\"}}")).isEqualTo(ReviewStatus.APPROVED);
        assertThat(map("{\"status\": \"PLATFORM_DEACTIVATED\", \"audit\": {\"status\": \"APPROVED\"}}"))
                .isEqualTo(ReviewStatus.BANNED);
        assertThat(map("{\"status\": \"FREEZE\"}")).isEqualTo(ReviewStatus.BANNED);
        // Seller tự ẩn không phải vi phạm.
        assertThat(map("{\"status\": \"SELLER_DEACTIVATED\", \"audit\": {\"status\": \"APPROVED\"}}"))
                .isEqualTo(ReviewStatus.APPROVED);
        assertThat(TiktokReviewConnector.toUpdate("1", detail("{\"audit\": {\"status\": \"NONE\"}}"), 1)).isEmpty();
        assertThat(TiktokReviewConnector.toUpdate("1", detail("{}"), 1)).isEmpty();
    }

    private static ReviewStatus map(String json) {
        return TiktokReviewConnector.toUpdate("1", detail(json), 1).orElseThrow().status();
    }

    @Test
    void approvedHasNoReasonsEvenIfSaleReturnsOldOnes() {
        ProductDetail product = detail("""
                {"audit": {"status": "APPROVED"},
                 "audit_failed_reasons": [{"position": "x", "reasons": ["cũ"]}]}""");
        assertThat(TiktokReviewConnector.toUpdate("1", product, 1).orElseThrow().reasons()).isEmpty();
    }

    @Test
    void missingProductIdIsIgnored() {
        assertThat(connector.onAuditChange(envelope("{\"status\": \"FAILED\"}"))).isEmpty();
        verify(client, never()).getProduct(anyString(), anyString());
        verify(reviews, never()).apply(any());
    }
}
