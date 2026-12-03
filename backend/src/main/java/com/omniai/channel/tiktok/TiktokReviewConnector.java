package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.AuditFailedReason;
import com.omniai.channel.tiktok.TiktokModels.ProductAuditEvent;
import com.omniai.channel.tiktok.TiktokModels.ProductDetail;
import com.omniai.channel.tiktok.TiktokModels.WebhookEnvelope;
import com.omniai.sync.ProductReviewService;
import com.omniai.sync.ProductReviewService.Reason;
import com.omniai.sync.ProductReviewService.ReviewUpdate;
import com.omniai.sync.ReviewStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Trạng thái duyệt sản phẩm TikTok Shop về hub (US-54, T-54.3). Owner: LucVT. Webhook PRODUCT_AUDIT_STATUS_CHANGE chỉ
 * dùng {@code product_id} (tên trường chưa đối chiếu); trạng thái và lý do đọc bằng Get Product theo docv2
 * ({@code audit.status}, {@code audit_failed_reasons}, {@code status}), nên event gửi lại / đến muộn vẫn ra trạng thái
 * hiện tại của sàn.
 */
@Component
public class TiktokReviewConnector {

    private static final Logger log = LoggerFactory.getLogger(TiktokReviewConnector.class);
    static final String CHANNEL = "TIKTOK";
    /** Trạng thái bán do sàn khoá (không phải seller tự ẩn). */
    static final Set<String> PLATFORM_BLOCKED = Set.of("PLATFORM_DEACTIVATED", "FREEZE");

    private final TiktokShopClient client;
    private final ProductReviewService reviews;

    public TiktokReviewConnector(TiktokShopClient client, ProductReviewService reviews) {
        this.client = client;
        this.reviews = reviews;
    }

    public Optional<ProductReviewService.Outcome> onAuditChange(WebhookEnvelope envelope) {
        ProductAuditEvent event = TiktokModels.JSON.treeToValue(envelope.data(), ProductAuditEvent.class);
        if (event == null || event.productId() == null || event.productId().isBlank()) {
            log.warn("TikTok: webhook {} PRODUCT_AUDIT_STATUS_CHANGE thiếu product_id", envelope.ttsNotificationId());
            return Optional.empty();
        }
        ProductDetail product = client.getProduct(envelope.shopId(), event.productId());
        if (product == null) {
            log.warn("TikTok: Get Product {} không trả dữ liệu", event.productId());
            return Optional.empty();
        }
        Optional<ReviewUpdate> update = toUpdate(event.productId(), product,
                firstPositive(product.updateTime(), event.updateTime(), envelope.timestamp()));
        if (update.isEmpty()) {
            log.debug("TikTok: sản phẩm {} chưa gửi duyệt (audit {}), bỏ qua", event.productId(), auditStatus(product));
            return Optional.empty();
        }
        return Optional.ofNullable(reviews.apply(update.get()));
    }

    /** Đổi Get Product sang trạng thái hub. Sàn khoá thì là BANNED, còn lại theo audit.status. NONE = chưa gửi duyệt. */
    static Optional<ReviewUpdate> toUpdate(String productId, ProductDetail product, long updateTimeSeconds) {
        Instant at = Instant.ofEpochSecond(updateTimeSeconds);
        String productStatus = product.status() == null ? "" : product.status();
        if (PLATFORM_BLOCKED.contains(productStatus)) {
            return Optional.of(new ReviewUpdate(CHANNEL, productId, ReviewStatus.BANNED, productStatus,
                    reasons(product), at));
        }
        String audit = auditStatus(product);
        ReviewStatus status = switch (audit) {
            case "AUDITING" -> ReviewStatus.REVIEWING;
            case "APPROVED", "PRE_APPROVED" -> ReviewStatus.APPROVED;
            case "FAILED" -> ReviewStatus.REJECTED;
            default -> null;
        };
        if (status == null) {
            return Optional.empty();
        }
        return Optional.of(new ReviewUpdate(CHANNEL, productId, status, audit,
                status == ReviewStatus.REJECTED ? reasons(product) : List.of(), at));
    }

    /** Mỗi {@code reasons[i]} đi với {@code suggestions[i]} nếu có. Chỉ lấy lý do của TikTok Shop (bỏ Tokopedia). */
    static List<Reason> reasons(ProductDetail product) {
        List<Reason> result = new ArrayList<>();
        if (product.auditFailedReasons() == null) {
            return result;
        }
        for (AuditFailedReason failed : product.auditFailedReasons()) {
            if (failed == null || (failed.listingPlatform() != null && !"TIKTOK_SHOP".equals(failed.listingPlatform()))) {
                continue;
            }
            List<String> texts = failed.reasons() == null ? List.of() : failed.reasons();
            List<String> suggestions = failed.suggestions() == null ? List.of() : failed.suggestions();
            int n = Math.max(texts.size(), suggestions.size());
            for (int i = 0; i < n; i++) {
                result.add(new Reason(failed.position(), i < texts.size() ? texts.get(i) : null,
                        i < suggestions.size() ? suggestions.get(i) : null));
            }
        }
        return result;
    }

    private static String auditStatus(ProductDetail product) {
        return product.audit() == null || product.audit().status() == null ? "NONE" : product.audit().status();
    }

    private static long firstPositive(long... values) {
        for (long v : values) {
            if (v > 0) {
                return v;
            }
        }
        return Instant.now().getEpochSecond();
    }
}
