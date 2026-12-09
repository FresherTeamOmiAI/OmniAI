package com.omniai.channel.shopee;

import com.omniai.sync.ProductChannelConnector;
import com.omniai.sync.ProductSnapshot;
import com.omniai.sync.SyncAspect;
import com.omniai.sync.SyncException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Đẩy sản phẩm hub ra Shopee qua Shop API có ký (docs/channel-api/shopee.md). Owner: TuTM (giá/tồn, T-50.2),
 * LucVT (tạo/sửa, T-49.2).
 * <ul>
 *   <li>PRODUCT: tải ảnh từ Supabase rồi {@code v2.media_space.upload_image}, sau đó {@code v2.product.add_item} (lần
 *   đầu, mang theo giá + tồn) hoặc {@code update_item}; ẩn/hiện bằng {@code unlist_item}. Mô tả là chữ thường
 *   (Shopee không nhận HTML): đoạn mô tả, hãng, thành phần INCI.</li>
 *   <li>PRICE: {@code update_price}. STOCK: {@code update_stock}.</li>
 * </ul>
 * Mã phía sàn là {@code item_id}; cũng có thể liên kết tay (POST /api/admin/sync/products/{id}/SHOPEE/link).
 * Sản phẩm 1 model: model_id = 0, kho mặc định (không gửi location_id).
 */
@Component
@ConditionalOnProperty(prefix = "omniai.channels.shopee", name = "sync-enabled", havingValue = "true", matchIfMissing = true)
public class ShopeeProductConnector implements ProductChannelConnector {

    static final String PRICE_PATH = "/api/v2/product/update_price";
    static final String STOCK_PATH = "/api/v2/product/update_stock";
    static final String UPLOAD_IMAGE_PATH = "/api/v2/media_space/upload_image";
    static final String ADD_ITEM_PATH = "/api/v2/product/add_item";
    static final String UPDATE_ITEM_PATH = "/api/v2/product/update_item";
    static final String UNLIST_ITEM_PATH = "/api/v2/product/unlist_item";
    static final int MAX_NAME = 120;
    static final int MAX_DESCRIPTION = 3000;
    static final int MAX_IMAGES = 9;

    private final ShopeeApiClient api;
    private final ShopeeChannelProperties props;
    private final RestClient http;
    /** storage_key của ảnh → image_id trên Shopee, để sửa sản phẩm không phải upload lại. Mất khi restart (chỉ tốn upload). */
    private final Map<String, String> uploaded = new ConcurrentHashMap<>();

    @Autowired
    public ShopeeProductConnector(ShopeeApiClient api, ShopeeChannelProperties props) {
        this(api, props, RestClient.create());
    }

    ShopeeProductConnector(ShopeeApiClient api, ShopeeChannelProperties props, RestClient http) {
        this.api = api;
        this.props = props;
        this.http = http;
    }

    @Override
    public String channel() {
        return "SHOPEE";
    }

    @Override
    public Set<SyncAspect> aspects() {
        return Set.of(SyncAspect.PRODUCT, SyncAspect.PRICE, SyncAspect.STOCK);
    }

    /** Lần đầu: add_item (mang giá, tồn), ẩn ngay nếu sản phẩm đang ẩn. Sau đó: update_item rồi unlist theo active. */
    @Override
    public String push(ProductSnapshot p, String externalId) {
        Long categoryId = props.getCategories().get(p.category());
        if (categoryId == null) {
            throw new SyncException("Chưa map danh mục '" + p.category() + "' sang category_id Shopee "
                    + "(omniai.channels.shopee.categories)", false);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("item_name", p.name().length() > MAX_NAME ? p.name().substring(0, MAX_NAME) : p.name());
        body.put("description", description(p));
        body.put("item_sku", p.sku());
        body.put("category_id", categoryId);
        body.put("weight", weightKg(p));
        body.put("image", Map.of("image_id_list", images(p)));
        body.put("brand", Map.of("brand_id", 0, "original_brand_name", String.valueOf(p.brand())));
        if (externalId == null || externalId.isBlank()) {
            body.put("original_price", requirePrice(p));
            body.put("seller_stock", List.of(Map.of("stock", p.stock())));
            body.put("logistic_info", List.of(Map.of("logistic_id", props.getLogisticId(), "enabled", true)));
            body.put("item_status", p.active() ? "NORMAL" : "UNLIST");
            long itemId = call(ADD_ITEM_PATH, body).path("item_id").asLong(0);
            if (itemId <= 0) {
                throw new SyncException("Shopee add_item không trả item_id", true);
            }
            return Long.toString(itemId);
        }
        long itemId = itemId(externalId);
        body.put("item_id", itemId);
        call(UPDATE_ITEM_PATH, body);
        call(UNLIST_ITEM_PATH, Map.of("item_list", List.of(Map.of("item_id", itemId, "unlist", !p.active()))));
        return Long.toString(itemId);
    }

    /** Mô tả chữ thường: đoạn mô tả, hãng, thành phần INCI; cắt ở {@value #MAX_DESCRIPTION} ký tự. */
    static String description(ProductSnapshot p) {
        StringBuilder text = new StringBuilder();
        if (p.description() != null && !p.description().isBlank()) {
            text.append(p.description().strip()).append("\n\n");
        }
        text.append("Thương hiệu: ").append(p.brand());
        if (p.ingredientsInci() != null && !p.ingredientsInci().isBlank()) {
            text.append("\nThành phần: ").append(p.ingredientsInci().strip());
        }
        return text.length() > MAX_DESCRIPTION ? text.substring(0, MAX_DESCRIPTION) : text.toString();
    }

    /** Dung tích (1 ml ≈ 1 g) + vỏ hộp, đổi ra kg. */
    private BigDecimal weightKg(ProductSnapshot p) {
        int grams = (p.sizeMl() == null ? 0 : p.sizeMl()) + props.getPackagingGrams();
        return BigDecimal.valueOf(Math.max(grams, 1)).movePointLeft(3);
    }

    private List<String> images(ProductSnapshot p) {
        if (p.imageUrls().isEmpty()) {
            throw new SyncException("Sản phẩm " + p.sku() + " chưa có ảnh công khai (thiếu ảnh hoặc SUPABASE_URL), "
                    + "Shopee bắt buộc ảnh", false);
        }
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < Math.min(p.imageUrls().size(), MAX_IMAGES); i++) {
            String key = i < p.imageKeys().size() ? p.imageKeys().get(i) : p.imageUrls().get(i);
            String url = p.imageUrls().get(i);
            ids.add(uploaded.computeIfAbsent(key, k -> upload(url)));
        }
        return ids;
    }

    private String upload(String url) {
        byte[] data;
        try {
            data = http.get().uri(url).retrieve().body(byte[].class);
        } catch (RestClientException e) {
            throw new SyncException("Không tải được ảnh " + url + ": " + e.getMessage(), true);
        }
        if (data == null || data.length == 0) {
            throw new SyncException("Ảnh " + url + " rỗng", false);
        }
        String name = url.substring(url.lastIndexOf('/') + 1);
        String imageId = call(UPLOAD_IMAGE_PATH, () -> api.upload(UPLOAD_IMAGE_PATH, "image", data,
                name.isBlank() ? "image.webp" : name)).path("image_info").path("image_id").asString("");
        if (imageId.isEmpty()) {
            throw new SyncException("Shopee upload_image không trả image_id", true);
        }
        return imageId;
    }

    private static long requirePrice(ProductSnapshot p) {
        if (p.price() == null || p.price() <= 0) {
            throw new SyncException("Sản phẩm " + p.sku() + " chưa có giá kênh SHOPEE", false);
        }
        return p.price();
    }

    @Override
    public void pushPrice(ProductSnapshot p, String externalId) {
        call(PRICE_PATH, Map.of("item_id", itemId(externalId),
                "price_list", List.of(Map.of("model_id", 0, "original_price", requirePrice(p)))));
    }

    @Override
    public void pushStock(ProductSnapshot p, String externalId) {
        call(STOCK_PATH, Map.of("item_id", itemId(externalId),
                "stock_list", List.of(Map.of("model_id", 0, "seller_stock", List.of(Map.of("stock", p.stock()))))));
    }

    private static long itemId(String externalId) {
        try {
            return Long.parseLong(externalId.trim());
        } catch (RuntimeException e) {
            throw new SyncException("item_id Shopee phải là số, đang là " + externalId, false);
        }
    }

    private JsonNode call(String path, Map<String, Object> body) {
        return call(path, () -> api.post(path, body));
    }

    /** Đổi lỗi Shopee sang SyncException; {@code failure_list} không rỗng là lỗi dữ liệu, không thử lại. */
    private static JsonNode call(String path, Supplier<JsonNode> request) {
        JsonNode response;
        try {
            response = request.get();
        } catch (ShopeeApiClient.ShopeeApiException e) {
            throw new SyncException(e.getMessage(), e.retryable());
        }
        JsonNode failures = response.path("failure_list");
        if (failures.isArray() && !failures.isEmpty()) {
            throw new SyncException("Shopee " + path + " từ chối: " + failures, false);
        }
        return response;
    }
}
