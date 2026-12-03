package com.omniai.sim.tiktok.review;

import com.omniai.sim.tiktok.common.ApiException;
import com.omniai.sim.tiktok.common.Ids;
import com.omniai.sim.tiktok.common.TiktokErrorCode;
import com.omniai.sim.tiktok.order.OrderBook;
import com.omniai.sim.tiktok.order.OrderModels.LineItem;
import com.omniai.sim.tiktok.order.OrderModels.Order;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.product.ProductModels.StoredProduct;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Đánh giá sản phẩm của simulator (US-55, T-55.2). <b>Không phải API TikTok</b>: TikTok Shop không cho seller đọc
 * đánh giá (docs/channel-api/tiktok.md mục 7.2); hub (T-55.3) đọc chủ động bằng
 * {@code GET /product/202309/reviews}, hình dạng chốt ở docs/channel-api/de-xuat-event-US54-US55.md. Giữ trong bộ nhớ.
 */
@Component
public class ReviewBook {

    public static final int MAX_PAGE_SIZE = 50;
    static final int MAX_CONTENT = 2000;

    /**
     * 1 đánh giá. {@code create_time} là giây Unix.
     */
    public record Review(String reviewId, String productId, String skuId, String orderId, int rating, String content,
                         String buyerNickname, long createTime) {
    }

    /** data của GET /product/202309/reviews. {@code next_page_token} rỗng khi hết. */
    public record ReviewPage(List<Review> reviews, String nextPageToken, int totalCount) {
    }

    /** Body của POST /sim/reviews (tạo đánh giá thay buyer). */
    public record NewReview(String productId, String orderId, String skuId, Integer rating, String content,
                            String buyerNickname) {
    }

    private final ProductCatalog products;
    private final OrderBook orders;
    private final Clock clock;
    private final Map<String, Review> reviews = new ConcurrentHashMap<>();

    public ReviewBook(ProductCatalog products, OrderBook orders, Clock clock) {
        this.products = products;
        this.orders = orders;
        this.clock = clock;
    }

    /**
     * Buyer để lại đánh giá. Có {@code order_id} thì đơn phải chứa sản phẩm đó (SKU và tên buyer lấy từ đơn);
     * không có thì dùng SKU đầu của sản phẩm. Sai dữ liệu: {@link IllegalArgumentException} (400 ở /sim).
     */
    public Review add(NewReview r) {
        if (r == null || r.productId() == null || r.productId().isBlank()) {
            throw new IllegalArgumentException("product_id là bắt buộc");
        }
        StoredProduct product = products.get(r.productId())
                .orElseThrow(() -> new IllegalArgumentException("Không có sản phẩm " + r.productId()));
        if (r.rating() == null || r.rating() < 1 || r.rating() > 5) {
            throw new IllegalArgumentException("rating phải từ 1 đến 5");
        }
        String content = r.content() == null ? "" : r.content().trim();
        if (content.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("content tối đa " + MAX_CONTENT + " ký tự");
        }
        String skuId = r.skuId();
        String nickname = r.buyerNickname();
        String orderId = r.orderId() == null || r.orderId().isBlank() ? null : r.orderId();
        if (orderId != null) {
            Order order = orders.get(orderId).orElseThrow(() -> new IllegalArgumentException("Không có đơn " + orderId));
            Optional<LineItem> line = order.lineItems().stream()
                    .filter(l -> r.productId().equals(l.productId())).findFirst();
            if (line.isEmpty()) {
                throw new IllegalArgumentException("Đơn " + orderId + " không có sản phẩm " + r.productId());
            }
            skuId = skuId == null ? line.get().skuId() : skuId;
            nickname = nickname == null && order.recipientAddress() != null ? order.recipientAddress().name() : nickname;
        }
        if (skuId == null) {
            skuId = product.skus().isEmpty() ? null : product.skus().getFirst().id();
        }
        final String sku = skuId;
        if (sku != null && product.skus().stream().noneMatch(s -> s.id().equals(sku))) {
            throw new IllegalArgumentException("Sản phẩm " + r.productId() + " không có SKU " + sku);
        }
        Review review = new Review(Ids.next(), r.productId(), sku, orderId, r.rating(), content,
                nickname == null || nickname.isBlank() ? "buyer_" + tail(Ids.next()) : nickname.trim(),
                clock.instant().getEpochSecond());
        reviews.put(review.reviewId(), review);
        return review;
    }

    /** Đánh giá của 1 sản phẩm, <b>mới trước</b> (hub dừng đọc khi gặp đánh giá đã lưu). */
    public ReviewPage page(String productId, int pageSize, String pageToken) {
        if (productId == null || productId.isBlank()) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "product_id is required.");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "page_size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        if (products.get(productId).isEmpty()) {
            throw new ApiException(TiktokErrorCode.PRODUCT_ID_NOT_EXIST, "product_id " + productId + ".");
        }
        List<Review> matched = sorted(reviews.values().stream().filter(r -> productId.equals(r.productId())).toList());
        int from = decodeToken(pageToken);
        int to = Math.min(matched.size(), from + pageSize);
        String next = to < matched.size() ? encodeToken(to) : "";
        return new ReviewPage(from >= matched.size() ? List.of() : matched.subList(from, to), next, matched.size());
    }

    /** Mọi đánh giá, mới trước (GET /sim/reviews, trang /ui). */
    public List<Review> all() {
        return sorted(new ArrayList<>(reviews.values()));
    }

    public void clear() {
        reviews.clear();
    }

    private static String tail(String id) {
        return id.substring(Math.max(0, id.length() - 6));
    }

    private static List<Review> sorted(List<Review> list) {
        return list.stream()
                .sorted(Comparator.comparingLong(Review::createTime).reversed()
                        .thenComparing(Review::reviewId, Comparator.reverseOrder()))
                .toList();
    }

    private static String encodeToken(int offset) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("r:" + offset).getBytes(StandardCharsets.UTF_8));
    }

    private static int decodeToken(String token) {
        if (token == null || token.isBlank()) {
            return 0;
        }
        try {
            String s = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            if (s.startsWith("r:")) {
                return Math.max(0, Integer.parseInt(s.substring(2)));
            }
        } catch (IllegalArgumentException e) {
            // rơi xuống lỗi chung
        }
        throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "page_token is invalid.");
    }
}
