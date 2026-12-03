package com.omniai.sim.tiktok.promotion;

import com.omniai.sim.tiktok.common.ApiException;
import com.omniai.sim.tiktok.common.Ids;
import com.omniai.sim.tiktok.common.TiktokErrorCode;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.product.ProductModels.StoredProduct;
import com.omniai.sim.tiktok.product.ProductModels.StoredSku;
import com.omniai.sim.tiktok.promotion.PromotionModels.Activity;
import com.omniai.sim.tiktok.promotion.PromotionModels.ActivityRequest;
import com.omniai.sim.tiktok.promotion.PromotionModels.ActivityResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.DeactivateResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.ProductPrice;
import com.omniai.sim.tiktok.promotion.PromotionModels.ProductsResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.SearchResult;
import com.omniai.sim.tiktok.promotion.PromotionModels.SkuPrice;
import com.omniai.sim.tiktok.promotion.PromotionModels.StoredSkuPrice;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Khuyến mãi của shop trên sàn (T-52.3, US-52). Hub tạo activity, gắn giá khuyến mãi theo SKU, sửa thời gian, tắt.
 * Luật theo docv2: tiêu đề duy nhất và ≤ 50 ký tự, bắt đầu không trước hiện tại (trừ khi sửa activity đang chạy giữ
 * nguyên giờ bắt đầu), sản phẩm phải có trong shop, giá khuyến mãi &lt; giá SKU, 1 SKU không ở 2 activity
 * NOT_START/ONGOING giao nhau, activity đã tắt / hết hạn thì không sửa được.
 */
@Component
public class PromotionBook {

    static final int MAX_TITLE = 50;
    /** Sàn cho lệch vài giây khi hub gửi begin_time = "bây giờ". */
    static final long BEGIN_GRACE_SECONDS = 300;

    private final ProductCatalog products;
    private final Clock clock;
    private final Map<String, Stored> activities = new ConcurrentHashMap<>();

    private static final class Stored {
        final String id;
        String title;
        final String type;
        final String productLevel;
        long beginTime;
        long endTime;
        boolean deactivated;
        final long createTime;
        long updateTime;
        final Map<String, StoredSkuPrice> skus = new LinkedHashMap<>();

        Stored(String id, String title, String type, String productLevel, long beginTime, long endTime, long now) {
            this.id = id;
            this.title = title;
            this.type = type;
            this.productLevel = productLevel;
            this.beginTime = beginTime;
            this.endTime = endTime;
            this.createTime = now;
            this.updateTime = now;
        }
    }

    public PromotionBook(ProductCatalog products, Clock clock) {
        this.products = products;
        this.clock = clock;
    }

    private long now() {
        return clock.instant().getEpochSecond();
    }

    public synchronized ActivityResult create(ActivityRequest body) {
        if (body == null) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "body is required.");
        }
        String title = checkTitle(body.title(), null);
        if (body.activityType() == null || !PromotionModels.SUPPORTED_TYPES.contains(body.activityType())) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS,
                    "activity_type must be one of " + PromotionModels.SUPPORTED_TYPES + " in this simulator.");
        }
        String level = body.productLevel() == null ? "VARIATION" : body.productLevel();
        if (!List.of("PRODUCT", "VARIATION").contains(level)) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "product_level must be PRODUCT or VARIATION.");
        }
        long now = now();
        checkPeriod(body.beginTime(), body.endTime(), now, true);
        Stored a = new Stored(Ids.next(), title, body.activityType(), level, body.beginTime(), body.endTime(), now);
        activities.put(a.id, a);
        return result(a);
    }

    public synchronized ActivityResult update(String activityId, ActivityRequest body) {
        Stored a = editable(activityId);
        if (body == null) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "body is required.");
        }
        long now = now();
        String title = checkTitle(body.title(), a.id);
        boolean started = a.beginTime <= now;
        if (started && body.beginTime() != null && body.beginTime() != a.beginTime) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "Not allowed to update the beginning time of activity.");
        }
        checkPeriod(body.beginTime(), body.endTime(), now, !started);
        a.title = title;
        a.beginTime = body.beginTime();
        a.endTime = body.endTime();
        a.updateTime = now;
        return result(a);
    }

    /** Thêm hoặc sửa giá SKU trong activity. VARIATION: theo từng SKU; PRODUCT: mọi SKU của sản phẩm cùng giá. */
    public synchronized ProductsResult updateProducts(String activityId, List<ProductPrice> list) {
        Stored a = editable(activityId);
        if (list == null || list.isEmpty()) {
            throw new ApiException(TiktokErrorCode.PROMO_PRODUCTS_EMPTY);
        }
        Map<String, StoredSkuPrice> incoming = new LinkedHashMap<>();
        for (ProductPrice p : list) {
            if (p == null || p.id() == null || p.id().isBlank()) {
                throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "products[].id is required.");
            }
            StoredProduct product = products.get(p.id())
                    .orElseThrow(() -> new ApiException(TiktokErrorCode.PROMO_PRODUCT_NOT_IN_SHOP, "product_id " + p.id() + "."));
            if ("PRODUCT".equals(a.productLevel)) {
                if (p.skus() != null && !p.skus().isEmpty()) {
                    throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS,
                            "`sku` must be `[]` for activities of which `product_level==PRODUCT`.");
                }
                for (StoredSku s : product.skus()) {
                    incoming.put(s.id(), price(product, s, p.activityPriceAmount()));
                }
            } else {
                if (p.skus() == null || p.skus().isEmpty()) {
                    throw new ApiException(TiktokErrorCode.PROMO_INVALID_SKU, "skus is required when product_level==VARIATION.");
                }
                for (SkuPrice sp : p.skus()) {
                    StoredSku s = product.skus().stream().filter(x -> x.id().equals(sp.id())).findFirst()
                            .orElseThrow(() -> new ApiException(TiktokErrorCode.PROMO_INVALID_SKU, "sku_id " + sp.id() + "."));
                    incoming.put(s.id(), price(product, s, sp.activityPriceAmount()));
                }
            }
        }
        for (String skuId : incoming.keySet()) {
            for (Stored other : activities.values()) {
                if (other != a && other.skus.containsKey(skuId) && isLive(other) && overlaps(a, other)) {
                    throw new ApiException(TiktokErrorCode.PROMO_PRODUCT_CONFLICT, "sku_id " + skuId + " is in activity "
                            + other.id + ".");
                }
            }
        }
        a.skus.putAll(incoming);
        a.updateTime = now();
        return new ProductsResult(a.id, a.title, status(a), a.updateTime, incoming.size());
    }

    public synchronized ProductsResult removeProducts(String activityId, List<String> productIds, List<String> skuIds) {
        Stored a = editable(activityId);
        boolean noProducts = productIds == null || productIds.isEmpty();
        boolean noSkus = skuIds == null || skuIds.isEmpty();
        if (noProducts && noSkus) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "product_ids or sku_ids is required.");
        }
        int before = a.skus.size();
        if (!noProducts) {
            a.skus.values().removeIf(s -> productIds.contains(s.productId()));
        }
        if (!noSkus) {
            a.skus.keySet().removeIf(skuIds::contains);
        }
        if (a.skus.size() == before) {
            throw new ApiException(TiktokErrorCode.PROMO_PRODUCTS_NOT_IN_PROMOTION);
        }
        a.updateTime = now();
        return new ProductsResult(a.id, a.title, status(a), a.updateTime, before - a.skus.size());
    }

    public synchronized DeactivateResult deactivate(String activityId) {
        Stored a = existing(activityId);
        if (a.deactivated) {
            throw new ApiException(TiktokErrorCode.PROMO_DEACTIVATED);
        }
        a.deactivated = true;
        a.updateTime = now();
        return new DeactivateResult(a.id, a.title, "DEACTIVATED", a.updateTime);
    }

    public Activity get(String activityId) {
        return view(existing(activityId));
    }

    public SearchResult search(String status, String title, Integer pageSize, String pageToken) {
        int size = pageSize == null ? 20 : pageSize;
        if (size < 1 || size > 100) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "page_size must be between 1 and 100.");
        }
        List<Activity> all = activities.values().stream().map(this::view)
                .filter(v -> status == null || status.isBlank() || status.equals(v.status()))
                .filter(v -> title == null || title.isBlank() || v.title().contains(title))
                .sorted(Comparator.comparingLong(Activity::createTime).reversed().thenComparing(Activity::activityId))
                .toList();
        int from;
        try {
            from = pageToken == null || pageToken.isBlank() ? 0 : Integer.parseInt(pageToken);
        } catch (NumberFormatException e) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "page_token is invalid.");
        }
        int to = Math.min(all.size(), from + size);
        return new SearchResult(from >= all.size() ? List.of() : all.subList(from, to), all.size(),
                to < all.size() ? Integer.toString(to) : "");
    }

    public List<Activity> all() {
        return search(null, null, 100, null).activities();
    }

    public Optional<Activity> find(String activityId) {
        Stored a = activities.get(activityId);
        return a == null ? Optional.empty() : Optional.of(view(a));
    }

    public void clear() {
        activities.clear();
    }

    // ---------- nội bộ ----------

    private Stored existing(String activityId) {
        Stored a = activityId == null ? null : activities.get(activityId);
        if (a == null) {
            throw new ApiException(TiktokErrorCode.PROMO_NOT_EXIST, "activity_id " + activityId + ".");
        }
        return a;
    }

    private Stored editable(String activityId) {
        Stored a = existing(activityId);
        if (a.deactivated) {
            throw new ApiException(TiktokErrorCode.PROMO_DEACTIVATED);
        }
        if (a.endTime <= now()) {
            throw new ApiException(TiktokErrorCode.PROMO_EXPIRED);
        }
        return a;
    }

    private String checkTitle(String title, String selfId) {
        if (title == null || title.isBlank()) {
            throw new ApiException(TiktokErrorCode.PROMO_TITLE_EMPTY);
        }
        String t = title.trim();
        if (t.length() > MAX_TITLE) {
            throw new ApiException(TiktokErrorCode.PROMO_TITLE_TOO_LONG);
        }
        boolean taken = activities.values().stream().anyMatch(a -> !a.id.equals(selfId) && a.title.equals(t));
        if (taken) {
            throw new ApiException(TiktokErrorCode.PROMO_DUPLICATE_TITLE);
        }
        return t;
    }

    private static void checkPeriod(Long begin, Long end, long now, boolean checkBegin) {
        if (begin == null || end == null || end <= begin) {
            throw new ApiException(TiktokErrorCode.PROMO_INVALID_PARAMS, "begin_time and end_time are required, end_time > begin_time.");
        }
        if (checkBegin && begin < now - BEGIN_GRACE_SECONDS) {
            throw new ApiException(TiktokErrorCode.PROMO_BEGIN_BEFORE_NOW);
        }
    }

    private static StoredSkuPrice price(StoredProduct product, StoredSku sku, String amount) {
        BigDecimal deal;
        try {
            deal = new BigDecimal(amount == null ? "" : amount.trim());
        } catch (NumberFormatException e) {
            throw new ApiException(TiktokErrorCode.PROMO_PRICE_INVALID, "sku_id " + sku.id() + ".");
        }
        BigDecimal list = new BigDecimal(sku.priceAmount());
        if (deal.signum() <= 0 || deal.compareTo(list) >= 0) {
            throw new ApiException(TiktokErrorCode.PROMO_PRICE_INVALID,
                    "sku_id " + sku.id() + ": must be > 0 and < " + sku.priceAmount() + ".");
        }
        return new StoredSkuPrice(product.id(), sku.id(), sku.sellerSku(), deal.stripTrailingZeros().toPlainString());
    }

    private boolean isLive(Stored a) {
        String s = status(a);
        return "NOT_START".equals(s) || "ONGOING".equals(s);
    }

    private static boolean overlaps(Stored a, Stored b) {
        return a.beginTime < b.endTime && b.beginTime < a.endTime;
    }

    private String status(Stored a) {
        if (a.deactivated) {
            return "DEACTIVATED";
        }
        long now = now();
        if (now >= a.endTime) {
            return "EXPIRED";
        }
        return now < a.beginTime ? "NOT_START" : "ONGOING";
    }

    private ActivityResult result(Stored a) {
        return new ActivityResult(a.id, a.title, status(a), a.createTime, a.updateTime);
    }

    private Activity view(Stored a) {
        return new Activity(a.id, a.title, a.type, a.productLevel, a.beginTime, a.endTime, status(a), a.createTime,
                a.updateTime, List.copyOf(new ArrayList<>(a.skus.values())));
    }
}
