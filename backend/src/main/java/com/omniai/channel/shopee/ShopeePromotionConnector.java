package com.omniai.channel.shopee;

import com.omniai.sync.PromotionChannelConnector;
import com.omniai.sync.PromotionSnapshot;
import com.omniai.sync.SyncException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Khuyến mãi hub → Shopee (T-52.2, US-52, decisions #75), qua Shop API có ký. Owner: LucVT.
 * <ul>
 *   <li>VOUCHER = voucher shop {@code v2.voucher.*}: {@code voucher_type 1}, {@code reward_type 1} (giảm số tiền),
 *   {@code min_basket_price} = đơn tối thiểu, {@code usage_quantity} = {@value #VOUCHER_USAGE} (hub chưa có giới hạn lượt).</li>
 *   <li>FLASH_SALE = giảm giá sản phẩm {@code v2.discount.*}: giá theo item ({@code item_promotion_price}), SKU chưa
 *   lên Shopee bị bỏ qua; không SKU nào lên sàn thì lỗi không thử lại. "Shop Flash Sale" của Shopee đi theo khung giờ
 *   sàn cấp nên không dùng.</li>
 *   <li>Bắt đầu trong quá khứ thì dời thành bây giờ + {@value #BEGIN_LEAD_SECONDS} s (như TikTok, decisions #64);
 *   khuyến mãi đang chạy giữ giờ bắt đầu. Đã kết thúc / không còn trên sàn mà bật lại thì tạo mới.</li>
 *   <li>Mã phía sàn: {@code voucher:<voucher_id>} hoặc {@code discount:<discount_id>}.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "omniai.channels.shopee", name = "sync-enabled", havingValue = "true", matchIfMissing = true)
public class ShopeePromotionConnector implements PromotionChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(ShopeePromotionConnector.class);
    static final String CHANNEL = "SHOPEE";
    static final int MAX_NAME = 90;
    static final long BEGIN_LEAD_SECONDS = 10;
    static final int VOUCHER_USAGE = 1000;
    static final String ADD_VOUCHER = "/api/v2/voucher/add_voucher";
    static final String UPDATE_VOUCHER = "/api/v2/voucher/update_voucher";
    static final String END_VOUCHER = "/api/v2/voucher/end_voucher";
    static final String DELETE_VOUCHER = "/api/v2/voucher/delete_voucher";
    static final String GET_VOUCHER = "/api/v2/voucher/get_voucher";
    static final String ADD_DISCOUNT = "/api/v2/discount/add_discount";
    static final String UPDATE_DISCOUNT = "/api/v2/discount/update_discount";
    static final String ADD_DISCOUNT_ITEM = "/api/v2/discount/add_discount_item";
    static final String UPDATE_DISCOUNT_ITEM = "/api/v2/discount/update_discount_item";
    static final String DELETE_DISCOUNT_ITEM = "/api/v2/discount/delete_discount_item";
    static final String END_DISCOUNT = "/api/v2/discount/end_discount";
    static final String DELETE_DISCOUNT = "/api/v2/discount/delete_discount";
    static final String GET_DISCOUNT = "/api/v2/discount/get_discount";

    private final ShopeeApiClient api;
    private final Clock clock;

    public ShopeePromotionConnector(ShopeeApiClient api, Clock clock) {
        this.api = api;
        this.clock = clock;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public boolean supports(String type) {
        return "VOUCHER".equals(type) || "FLASH_SALE".equals(type);
    }

    @Override
    public Pushed push(PromotionSnapshot p, String externalId, Set<String> pushedSkus) {
        ExternalId ext = ExternalId.parse(externalId);
        return "VOUCHER".equals(p.type()) ? pushVoucher(p, ext) : pushDiscount(p, ext);
    }

    @Override
    public void deactivate(String externalId) {
        ExternalId ext = ExternalId.parse(externalId);
        if (ext == null) {
            return;
        }
        boolean voucher = ext.voucher();
        JsonNode current = find(voucher ? GET_VOUCHER : GET_DISCOUNT, voucher ? "voucher_id" : "discount_id", ext.id());
        String status = current == null ? "expired" : current.path("status").asString("");
        Map<String, Object> body = Map.of(voucher ? "voucher_id" : "discount_id", ext.id());
        switch (status) {
            case "upcoming" -> call(voucher ? DELETE_VOUCHER : DELETE_DISCOUNT, body);
            case "ongoing" -> call(voucher ? END_VOUCHER : END_DISCOUNT, body);
            default -> log.info("Khuyến mãi Shopee {} đã kết thúc / không còn: coi như xong", externalId);
        }
    }

    // ---------- voucher ----------

    private Pushed pushVoucher(PromotionSnapshot p, ExternalId ext) {
        JsonNode current = ext != null && ext.voucher() ? find(GET_VOUCHER, "voucher_id", ext.id()) : null;
        String status = current == null ? null : current.path("status").asString("");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("voucher_name", name(p));
        body.put("discount_amount", require(p.discountAmount(), "số tiền giảm"));
        body.put("min_basket_price", p.minOrderAmount() == null ? 0 : p.minOrderAmount());
        body.put("usage_quantity", VOUCHER_USAGE);
        body.put("end_time", p.endsAt().getEpochSecond());
        if (status == null || "expired".equals(status)) {
            body.put("voucher_code", require(p.voucherCode(), "mã voucher"));
            body.put("start_time", begin(p.startsAt()));
            body.put("voucher_type", 1);
            body.put("reward_type", 1);
            long id = call(ADD_VOUCHER, body).path("voucher_id").asLong(0);
            if (id <= 0) {
                throw new SyncException("Shopee add_voucher không trả voucher_id", true);
            }
            return new Pushed(new ExternalId(true, id).toString(), Set.of());
        }
        body.put("voucher_id", ext.id());
        if ("upcoming".equals(status)) {
            body.put("voucher_code", require(p.voucherCode(), "mã voucher"));
            body.put("start_time", begin(p.startsAt()));
        }
        call(UPDATE_VOUCHER, body);
        return new Pushed(ext.toString(), Set.of());
    }

    // ---------- giảm giá sản phẩm ----------

    private Pushed pushDiscount(PromotionSnapshot p, ExternalId ext) {
        Map<Long, Long> prices = new LinkedHashMap<>();
        for (PromotionSnapshot.Item item : p.items()) {
            if (item.listingId() == null) {
                log.info("Khuyến mãi {}: SKU {} chưa có trên Shopee, bỏ qua", p.promotionId(), item.sku());
                continue;
            }
            try {
                prices.put(Long.parseLong(item.listingId().trim()), item.salePrice());
            } catch (NumberFormatException e) {
                throw new SyncException("item_id Shopee phải là số, đang là " + item.listingId(), false);
            }
        }
        if (prices.isEmpty()) {
            throw new SyncException("Chưa có SKU nào của khuyến mãi trên Shopee (đồng bộ sản phẩm trước)", false);
        }

        JsonNode current = ext != null && !ext.voucher() ? find(GET_DISCOUNT, "discount_id", ext.id()) : null;
        String status = current == null ? null : current.path("status").asString("");
        long discountId;
        Set<Long> onShopee = new LinkedHashSet<>();
        if (status == null || "expired".equals(status)) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("discount_name", name(p));
            body.put("start_time", begin(p.startsAt()));
            body.put("end_time", p.endsAt().getEpochSecond());
            discountId = call(ADD_DISCOUNT, body).path("discount_id").asLong(0);
            if (discountId <= 0) {
                throw new SyncException("Shopee add_discount không trả discount_id", true);
            }
        } else {
            discountId = ext.id();
            current.path("item_list").forEach(i -> onShopee.add(i.path("item_id").asLong()));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("discount_id", discountId);
            body.put("discount_name", name(p));
            if ("upcoming".equals(status)) {
                body.put("start_time", begin(p.startsAt()));
            }
            body.put("end_time", p.endsAt().getEpochSecond());
            call(UPDATE_DISCOUNT, body);
        }

        List<Map<String, Object>> added = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        prices.forEach((itemId, price) -> (onShopee.contains(itemId) ? changed : added)
                .add(Map.of("item_id", itemId, "item_promotion_price", price, "purchase_limit", 0)));
        if (!added.isEmpty()) {
            itemCall(ADD_DISCOUNT_ITEM, Map.of("discount_id", discountId, "item_list", added));
        }
        if (!changed.isEmpty()) {
            itemCall(UPDATE_DISCOUNT_ITEM, Map.of("discount_id", discountId, "item_list", changed));
        }
        for (Long stale : onShopee) {
            if (!prices.containsKey(stale)) {
                itemCall(DELETE_DISCOUNT_ITEM, Map.of("discount_id", discountId, "item_id", stale));
            }
        }
        Set<String> skus = new LinkedHashSet<>();
        prices.keySet().forEach(id -> skus.add(Long.toString(id)));
        return new Pushed(new ExternalId(false, discountId).toString(), skus);
    }

    /** Lỗi từng item ({@code error_list}) là lỗi dữ liệu (giá ≥ giá gốc, item ở discount khác...): không thử lại. */
    private void itemCall(String path, Map<String, Object> body) {
        JsonNode errors = call(path, body).path("error_list");
        if (errors.isArray() && !errors.isEmpty()) {
            List<String> messages = new ArrayList<>();
            errors.forEach(e -> messages.add(e.path("item_id").asString() + ": " + e.path("fail_message").asString()));
            throw new SyncException("Shopee " + path + " từ chối: " + String.join("; ", messages), false);
        }
    }

    // ---------- tiện ích ----------

    static String name(PromotionSnapshot p) {
        String name = p.name() == null ? "Khuyến mãi" : p.name().trim();
        if (name.length() > MAX_NAME) {
            name = name.substring(0, MAX_NAME).trim();
        }
        return name + " #" + p.promotionId();
    }

    private long begin(Instant startsAt) {
        return Math.max(startsAt.getEpochSecond(), clock.instant().getEpochSecond() + BEGIN_LEAD_SECONDS);
    }

    private static <T> T require(T value, String what) {
        if (value == null) {
            throw new SyncException("Khuyến mãi thiếu " + what, false);
        }
        return value;
    }

    /** get_voucher / get_discount; không còn trên sàn thì null. */
    private JsonNode find(String path, String param, long id) {
        try {
            return api.get(path, Map.of(param, Long.toString(id)));
        } catch (ShopeeApiClient.ShopeeApiException e) {
            if (e.error().endsWith("error_not_found")) {
                return null;
            }
            throw new SyncException(e.getMessage(), e.retryable());
        }
    }

    private JsonNode call(String path, Map<String, Object> body) {
        try {
            return api.post(path, body);
        } catch (ShopeeApiClient.ShopeeApiException e) {
            throw new SyncException(e.getMessage(), e.retryable());
        }
    }

    /** {@code voucher:<id>} hoặc {@code discount:<id>}. */
    record ExternalId(boolean voucher, long id) {
        static ExternalId parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            int i = raw.indexOf(':');
            String kind = i > 0 ? raw.substring(0, i) : "";
            try {
                if ("voucher".equals(kind) || "discount".equals(kind)) {
                    return new ExternalId("voucher".equals(kind), Long.parseLong(raw.substring(i + 1)));
                }
            } catch (NumberFormatException ignored) {
                // rơi xuống lỗi chung
            }
            throw new SyncException("Mã khuyến mãi Shopee phải có dạng voucher:<id> hoặc discount:<id>, đang là " + raw, false);
        }

        @Override
        public String toString() {
            return (voucher ? "voucher:" : "discount:") + id;
        }
    }
}
