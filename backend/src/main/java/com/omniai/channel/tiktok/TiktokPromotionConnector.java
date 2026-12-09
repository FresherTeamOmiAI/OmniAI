package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokTokenManager.NotAuthorizedException;
import com.omniai.sync.PromotionChannelConnector;
import com.omniai.sync.PromotionSnapshot;
import com.omniai.sync.SyncException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Khuyến mãi hub → TikTok Shop (T-52.1, US-52). Flash sale = activity {@code FLASHSALE}, {@code product_level}
 * VARIATION, giá theo SKU ({@code activity_price_amount}). TikTok không có API tạo voucher (docv2 chỉ có Get / Search
 * Coupon) nên voucher là UNSUPPORTED. Owner: TuTM.
 * <ul>
 *   <li>Tiêu đề: tên khuyến mãi (≤ 40 ký tự) + {@code " #<id>"} để luôn duy nhất và ≤ 50 ký tự như docv2.</li>
 *   <li>Bắt đầu: TikTok không nhận {@code begin_time} trong quá khứ, nên khuyến mãi đã bắt đầu trên hub được tạo với
 *       {@code begin_time} = bây giờ + {@link #BEGIN_LEAD_SECONDS}; activity đang chạy thì giữ nguyên giờ bắt đầu.</li>
 *   <li>SKU chưa có trên TikTok (chưa đồng bộ sản phẩm) bị bỏ qua; không SKU nào lên sàn thì lỗi không thử lại.</li>
 *   <li>Activity đã bị tắt / hết hạn trên sàn mà admin bật lại trên hub thì tạo activity mới. Tiêu đề activity cũ vẫn
 *       còn trên sàn (docv2 báo {@code 17029004 Duplicate activity title}) nên bản tạo lại thêm hậu tố
 *       {@code -<giờ tạo base36>} (T-58.4, US-52 TC-52-04).</li>
 * </ul>
 */
@Component
public class TiktokPromotionConnector implements PromotionChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(TiktokPromotionConnector.class);
    static final String CHANNEL = "TIKTOK";
    static final int MAX_NAME = 40;
    static final long BEGIN_LEAD_SECONDS = 10;
    static final int NO_LIMIT = -1;

    private final TiktokShopClient client;
    private final TiktokTokenManager tokens;
    private final Clock clock;

    public TiktokPromotionConnector(TiktokShopClient client, TiktokTokenManager tokens, Clock clock) {
        this.client = client;
        this.tokens = tokens;
        this.clock = clock;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public boolean supports(String type) {
        return "FLASH_SALE".equals(type);
    }

    @Override
    public String unsupportedReason(String type) {
        return "VOUCHER".equals(type)
                ? "TikTok Shop không có API tạo voucher (docv2 chỉ có Get / Search Coupon); tạo voucher trong Seller Center"
                : PromotionChannelConnector.super.unsupportedReason(type);
    }

    @Override
    public boolean ready() {
        return tokens.activeShopId().isPresent();
    }

    @Override
    public Pushed push(PromotionSnapshot p, String externalId, Set<String> pushedSkus) {
        String shopId = shopId();
        Map<String, List<TiktokModels.ActivitySkuPrice>> byProduct = new LinkedHashMap<>();
        Set<String> skus = new LinkedHashSet<>();
        for (PromotionSnapshot.Item item : p.items()) {
            if (item.listingId() == null) {
                log.info("Khuyến mãi {}: SKU {} chưa có trên TikTok, bỏ qua", p.promotionId(), item.sku());
                continue;
            }
            int i = item.listingId().indexOf(':');
            if (i <= 0 || i == item.listingId().length() - 1) {
                throw new SyncException("Mã TikTok phải có dạng <product_id>:<sku_id>, đang là " + item.listingId(), false);
            }
            String productId = item.listingId().substring(0, i);
            String skuId = item.listingId().substring(i + 1);
            byProduct.computeIfAbsent(productId, k -> new ArrayList<>())
                    .add(new TiktokModels.ActivitySkuPrice(skuId, Long.toString(item.salePrice()), NO_LIMIT, NO_LIMIT));
            skus.add(skuId);
        }
        if (skus.isEmpty()) {
            throw new SyncException("Chưa có SKU nào của khuyến mãi trên TikTok (đồng bộ sản phẩm trước)", false);
        }

        String activityId = externalId;
        Long keepBegin = null;
        boolean recreated = false;
        if (activityId != null) {
            TiktokModels.Activity current = call(() -> client.getActivity(shopId, externalId));
            if (current == null || "DEACTIVATED".equals(current.status()) || "EXPIRED".equals(current.status())) {
                activityId = null; // bật lại sau khi đã tắt / hết hạn: tạo activity mới
                recreated = true;
                pushedSkus = Set.of();
            } else if ("ONGOING".equals(current.status())) {
                keepBegin = current.beginTime();
            }
        }

        String title = recreated ? recreatedTitle(p, clock.instant()) : title(p);
        TiktokModels.ActivityBody body = new TiktokModels.ActivityBody(title, "FLASHSALE", "VARIATION", "NORMAL",
                keepBegin != null ? keepBegin : begin(p.startsAt()), p.endsAt().getEpochSecond());
        if (activityId == null) {
            activityId = call(() -> client.createActivity(shopId, body)).activityId();
        } else {
            String id = activityId;
            call(() -> client.updateActivity(shopId, id, body));
        }

        List<TiktokModels.ActivityProduct> products = byProduct.entrySet().stream()
                .map(e -> new TiktokModels.ActivityProduct(e.getKey(), NO_LIMIT, NO_LIMIT, e.getValue()))
                .toList();
        String id = activityId;
        call(() -> {
            client.updateActivityProducts(shopId, id, new TiktokModels.ActivityProductsBody(products));
            return null;
        });

        Set<String> stale = new LinkedHashSet<>(pushedSkus);
        stale.removeAll(skus);
        if (!stale.isEmpty()) {
            call(() -> {
                client.removeActivityProducts(shopId, id, new TiktokModels.RemoveActivityProductsBody(null, List.copyOf(stale)));
                return null;
            });
        }
        return new Pushed(activityId, skus);
    }

    @Override
    public void deactivate(String externalId) {
        try {
            call(() -> {
                client.deactivateActivity(shopId(), externalId);
                return null;
            });
        } catch (SyncException e) {
            if (e.getCause() instanceof TiktokApiException api && (api.is(TiktokErrorCode.PROMO_DEACTIVATED)
                    || api.is(TiktokErrorCode.PROMO_EXPIRED) || api.is(TiktokErrorCode.PROMO_NOT_EXIST))) {
                log.info("Activity TikTok {} đã tắt / hết hạn / không còn: coi như xong", externalId);
                return;
            }
            throw e;
        }
    }

    static String title(PromotionSnapshot p) {
        return name(p, MAX_NAME) + " #" + p.promotionId();
    }

    /** Tiêu đề cho activity tạo lại: khác mọi activity cũ của cùng khuyến mãi, vẫn ≤ 50 ký tự (tên ≤ 34). */
    static String recreatedTitle(PromotionSnapshot p, Instant now) {
        String stamp = Long.toString(now.getEpochSecond(), 36);
        return name(p, MAX_NAME - 6) + " #" + p.promotionId() + "-" + stamp.substring(Math.max(0, stamp.length() - 5));
    }

    private static String name(PromotionSnapshot p, int max) {
        String name = p.name() == null ? "Khuyến mãi" : p.name().trim();
        return name.length() > max ? name.substring(0, max).trim() : name;
    }

    private long begin(Instant startsAt) {
        long earliest = clock.instant().getEpochSecond() + BEGIN_LEAD_SECONDS;
        return Math.max(startsAt.getEpochSecond(), earliest);
    }

    private String shopId() {
        return tokens.activeShopId()
                .orElseThrow(() -> new SyncException("Chưa có shop TikTok nào ủy quyền", false));
    }

    private interface Call<T> {
        T run();
    }

    /** Lỗi tạm thời (rate limit, lỗi nội bộ, 5xx, mạng) thì thử lại; lỗi dữ liệu / quyền thì không. */
    private static <T> T call(Call<T> body) {
        try {
            return body.run();
        } catch (TiktokApiException e) {
            boolean transientError = e.isTransient() || e.is(TiktokErrorCode.PROMO_INTERNAL_ERROR) || e.code() == -1;
            throw new SyncException(e.getMessage(), transientError, e);
        } catch (NotAuthorizedException e) {
            throw new SyncException(e.getMessage(), false, e);
        }
    }
}
