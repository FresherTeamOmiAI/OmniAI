package com.omniai.sync;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Trạng thái duyệt / vi phạm sản phẩm từ sàn về hub (US-54, T-54.3). Owner: LucVT. Connector của từng sàn (webhook
 * TikTok, push Shopee) đổi dữ liệu của sàn sang {@link ReviewUpdate} rồi gọi {@link #apply}; admin đọc qua
 * {@link #ofProducts}. Sàn báo mã sản phẩm mà hub không biết (chưa đẩy / chưa liên kết) thì bỏ qua.
 */
@Service
public class ProductReviewService {

    private static final Logger log = LoggerFactory.getLogger(ProductReviewService.class);
    private static final TypeReference<List<Reason>> REASONS = new TypeReference<>() {
    };
    static final int MAX_REASONS = 20;
    static final int MAX_TEXT = 1_000;

    /** 1 lý do từ chối: phần bị lỗi (vd. description), lý do ngắn, gợi ý sửa. Field nào sàn không có thì null. */
    public record Reason(String position, String reason, String suggestion) {
    }

    /**
     * @param channel           mã sales_channel (TIKTOK, SHOPEE)
     * @param externalProductId mã sản phẩm trên sàn (TikTok product_id, Shopee item_id)
     * @param channelStatus     giá trị gốc của sàn, để tra
     * @param channelUpdatedAt  giờ sàn đổi trạng thái; event cũ hơn bản đang lưu thì bỏ qua
     */
    public record ReviewUpdate(String channel, String externalProductId, ReviewStatus status, String channelStatus,
                               List<Reason> reasons, Instant channelUpdatedAt) {
        public ReviewUpdate {
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(externalProductId, "externalProductId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(channelStatus, "channelStatus");
            Objects.requireNonNull(channelUpdatedAt, "channelUpdatedAt");
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }

    public enum Outcome {
        SAVED,
        /** Đã có trạng thái mới hơn (event đến muộn / gửi lại). */
        STALE,
        /** Mã sản phẩm sàn không ứng với sản phẩm nào của hub. */
        UNKNOWN_PRODUCT
    }

    private final ProductReviewRepository repo;
    private final JsonMapper json;
    private final Clock clock;

    @Autowired
    public ProductReviewService(ProductReviewRepository repo, JsonMapper json) {
        this(repo, json, Clock.systemUTC());
    }

    ProductReviewService(ProductReviewRepository repo, JsonMapper json, Clock clock) {
        this.repo = repo;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public Outcome apply(ReviewUpdate update) {
        List<Long> productIds = repo.findProductIds(update.channel(), update.externalProductId());
        if (productIds.isEmpty()) {
            log.info("{}: trạng thái duyệt {} của sản phẩm {} không ứng với sản phẩm nào trên hub, bỏ qua",
                    update.channel(), update.channelStatus(), update.externalProductId());
            return Outcome.UNKNOWN_PRODUCT;
        }
        String reasons = json.writeValueAsString(trim(update.reasons()));
        Instant now = clock.instant();
        int written = 0;
        for (Long productId : productIds) {
            written += repo.upsertIfNewer(productId, update.channel(), update.status().name(),
                    cut(update.channelStatus(), 40), reasons, update.channelUpdatedAt(), now);
        }
        if (written == 0) {
            log.info("{}: bỏ qua trạng thái duyệt cũ của sản phẩm {} ({})", update.channel(),
                    update.externalProductId(), update.channelUpdatedAt());
            return Outcome.STALE;
        }
        log.info("{}: sản phẩm {} (hub {}) → {} ({})", update.channel(), update.externalProductId(), productIds,
                update.status(), update.channelStatus());
        return Outcome.SAVED;
    }

    @Transactional(readOnly = true)
    public List<ReviewView> ofProducts(Collection<Long> productIds) {
        return repo.findByIdProductIdIn(productIds).stream()
                .map(s -> new ReviewView(s.getId().getProductId(), s.getId().getChannel(), s.getStatus(),
                        s.getChannelStatus(), json.readValue(s.getReasons(), REASONS), s.getChannelUpdatedAt(),
                        s.getUpdatedAt()))
                .toList();
    }

    /** Dữ liệu từ sàn: giới hạn số lý do và độ dài, để 1 event lạ không làm phình DB / màn admin. */
    private static List<Reason> trim(List<Reason> reasons) {
        return reasons.stream().limit(MAX_REASONS)
                .map(r -> new Reason(cut(r.position(), MAX_TEXT), cut(r.reason(), MAX_TEXT), cut(r.suggestion(), MAX_TEXT)))
                .toList();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
