package com.omniai.rating;

import com.omniai.common.PageResponse;
import com.omniai.rating.RatingSource.RatingItem;
import com.omniai.rating.RatingSource.RatingPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Đánh giá sản phẩm từ sàn về hub (US-55, T-55.3). Owner: LucVT. Hub đọc chủ động từng sản phẩm đã đẩy lên sàn qua
 * {@link RatingSource}, mỗi trang mới trước, dừng khi gặp đánh giá cũ hơn mốc đã lưu. Chống trùng bằng khoá
 * (kênh, mã đánh giá, sản phẩm hub), nên đọc lại hay chồng lượt cũng không lưu 2 lần.
 */
@Service
public class ProductRatingService {

    private static final Logger log = LoggerFactory.getLogger(ProductRatingService.class);
    static final int MAX_CONTENT = 2_000;

    private final ProductRatingRepository repo;
    private final List<RatingSource> sources;
    private final RatingProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public ProductRatingService(ProductRatingRepository repo, List<RatingSource> sources, RatingProperties props,
                                TransactionTemplate tx) {
        this(repo, sources, props, tx, Clock.systemUTC());
    }

    ProductRatingService(ProductRatingRepository repo, List<RatingSource> sources, RatingProperties props,
                         TransactionTemplate tx, Clock clock) {
        this.repo = repo;
        this.sources = List.copyOf(sources);
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    /** Kết quả 1 lượt: số đánh giá mới lưu, số sản phẩm sàn đọc lỗi (lượt sau đọc lại). */
    public record SyncResult(int saved, int failedProducts) {
        SyncResult plus(SyncResult o) {
            return new SyncResult(saved + o.saved, failedProducts + o.failedProducts);
        }
    }

    /** 1 lượt cho mọi sàn. Sàn chưa sẵn sàng thì bỏ qua; 1 sản phẩm lỗi không chặn sản phẩm khác. */
    public SyncResult syncAll() {
        SyncResult total = new SyncResult(0, 0);
        for (RatingSource source : sources) {
            if (!source.ready()) {
                log.debug("{}: chưa sẵn sàng, bỏ qua lượt đọc đánh giá", source.channel());
                continue;
            }
            total = total.plus(sync(source));
        }
        return total;
    }

    SyncResult sync(RatingSource source) {
        int saved = 0;
        int failed = 0;
        for (String externalProductId : repo.listedProducts(source.channel())) {
            try {
                saved += syncProduct(source, externalProductId);
            } catch (RuntimeException e) {
                failed++;
                log.warn("{}: đọc đánh giá sản phẩm {} lỗi, lượt sau đọc lại: {}", source.channel(), externalProductId,
                        e.toString());
            }
        }
        if (saved > 0 || failed > 0) {
            log.info("{}: lưu {} đánh giá mới, {} sản phẩm đọc lỗi", source.channel(), saved, failed);
        }
        return new SyncResult(saved, failed);
    }

    private int syncProduct(RatingSource source, String externalProductId) {
        Optional<Instant> watermark = repo.watermark(source.channel(), externalProductId);
        int saved = 0;
        String token = null;
        for (int page = 0; page < props.maxPages(); page++) {
            RatingPage result = source.fetch(externalProductId, token, props.pageSize());
            boolean reachedOld = false;
            for (RatingItem item : result.items()) {
                // Mốc là đánh giá mới nhất đã lưu: cũ hơn hẳn thì các trang sau cũng đã lưu. Bằng mốc vẫn ghi
                // (2 đánh giá cùng giây), khoá chống trùng lo phần trùng.
                if (watermark.isPresent() && item.createdAt() != null && item.createdAt().isBefore(watermark.get())) {
                    reachedOld = true;
                    continue;
                }
                saved += save(source.channel(), externalProductId, item);
            }
            token = result.nextPageToken();
            if (reachedOld || token == null) {
                return saved;
            }
        }
        // Mốc đã nhảy lên đánh giá mới nhất nên lượt sau không quay lại phần cũ hơn: chỉ xảy ra khi 1 sản phẩm có hơn
        // max-pages × page-size đánh giá chưa lưu (lần đọc đầu), chấp nhận bỏ phần quá cũ.
        log.warn("{}: sản phẩm {} còn đánh giá sau {} trang, bỏ phần cũ hơn", source.channel(), externalProductId,
                props.maxPages());
        return saved;
    }

    /** Lưu 1 đánh giá cho mọi sản phẩm hub ứng với nó. Đánh giá sai dữ liệu (điểm ngoài 1–5, thiếu mã) thì bỏ. */
    private int save(String channel, String externalProductId, RatingItem item) {
        if (item.externalReviewId() == null || item.externalReviewId().isBlank() || item.rating() < 1
                || item.rating() > 5 || item.createdAt() == null) {
            log.warn("{}: bỏ đánh giá sai dữ liệu của sản phẩm {}: id={}, rating={}", channel, externalProductId,
                    item.externalReviewId(), item.rating());
            return 0;
        }
        List<Long> productIds = item.externalSkuId() == null || item.externalSkuId().isBlank() ? List.of()
                : repo.findBySku(channel, externalProductId + ":" + item.externalSkuId());
        if (productIds.isEmpty()) {
            productIds = repo.findByProduct(channel, externalProductId);
        }
        Instant now = clock.instant();
        List<Long> targets = productIds;
        Integer written = tx.execute(status -> {
            int n = 0;
            for (Long productId : targets) {
                n += repo.insertIfAbsent(productId, channel, cut(externalProductId, 64), cut(item.externalReviewId(), 64),
                        cut(item.externalOrderId(), 64), item.rating(), cut(blankToNull(item.content()), MAX_CONTENT),
                        maskName(item.buyerName()), item.createdAt(), now);
            }
            return n;
        });
        return Objects.requireNonNullElse(written, 0) > 0 ? 1 : 0;
    }

    // ---------- đọc cho admin ----------

    /** Đánh giá của 1 sản phẩm hub, mới nhất trước; {@code channel} null thì mọi kênh. */
    public ProductRatings ofProduct(long productId, String channel, int page, int size) {
        var result = repo.findForProduct(productId, channel,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("channelCreatedAt"), Sort.Order.desc("id"))))
                .map(RatingView::of);
        return new ProductRatings(repo.summarize(productId), PageResponse.of(result));
    }

    public record ProductRatings(List<RatingSummary> summary, PageResponse<RatingView> ratings) {
    }

    public record RatingView(long id, String channel, int rating, String content, String buyerName,
                             String externalOrderId, Instant channelCreatedAt) {
        static RatingView of(ProductRating r) {
            return new RatingView(r.getId(), r.getChannelCode(), r.getRating(), r.getContent(), r.getBuyerName(),
                    r.getExternalOrderId(), r.getChannelCreatedAt());
        }
    }

    // ---------- tiện ích ----------

    /**
     * Tên người mua chỉ lưu chữ cái đầu + {@code ***} ("Lan Nguyễn" → "L***"): admin đủ biết là 1 khách khác nhau,
     * hub không giữ thêm dữ liệu cá nhân của người chưa liên kết (decisions #61). Trống thì null.
     */
    static String maskName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return name.strip().codePoints().limit(1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append) + "***";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
