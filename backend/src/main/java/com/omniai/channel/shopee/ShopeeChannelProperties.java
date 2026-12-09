package com.omniai.channel.shopee;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** Khóa test của simulator Shopee (simulators/shopee). Không phải khóa sàn thật. Owner: ChienPX. */
@Component
@ConfigurationProperties(prefix = "omniai.channels.shopee")
public class ShopeeChannelProperties {

    private long partnerId = 2000001L;
    private String partnerKey = "test-partner-key";
    private long shopId = 10001L;
    private String accessToken = "test-access-token";
    /** Host Open API Shopee hub gọi ra (giá, tồn, send_message). S2 là simulator ở cổng 8091 ({@code SHOPEE_SIM_URL}). */
    private String apiBaseUrl = "http://localhost:8091";
    /** Tắt thì không có connector sản phẩm/giá/tồn SHOPEE trong khung đồng bộ. */
    private boolean syncEnabled = true;
    /** URL hub nhận push. Nằm trong chữ ký push nên phải trùng với simulator. */
    private String pushCallbackUrl = "http://127.0.0.1:8080/api/channels/shopee/push";
    /**
     * Danh mục hub (category.code) → category_id lá trên Shopee, dùng cho add_item (T-49.2). Thật: lấy từ
     * {@code v2.product.get_category}; mặc định là mã giả định (simulator nhận mọi id dương, decisions #73).
     * Khoá có dấu gạch trong YAML viết dạng {@code "[spot-treatment]": 101007}.
     */
    private Map<String, Long> categories = new HashMap<>(DEFAULT_CATEGORIES);
    /** Kênh vận chuyển bật cho sản phẩm mới ({@code logistic_info}). Thật: lấy từ {@code v2.logistics.get_channel_list}. */
    private long logisticId = 50_011L;
    /** Khối lượng vỏ hộp (gram) cộng vào dung tích (1 ml ≈ 1 g) để ra {@code weight} (kg). */
    private int packagingGrams = 50;

    public static final Map<String, Long> DEFAULT_CATEGORIES = Map.of(
            "cleanser", 101_001L, "toner", 101_002L, "serum", 101_003L, "moisturizer", 101_004L,
            "sunscreen", 101_005L, "exfoliant", 101_006L, "spot-treatment", 101_007L, "mask", 101_008L,
            "eye-cream", 101_009L, "lip-care", 101_010L);

    public Map<String, Long> getCategories() {
        return categories;
    }

    public void setCategories(Map<String, Long> categories) {
        this.categories = categories;
    }

    public long getLogisticId() {
        return logisticId;
    }

    public void setLogisticId(long logisticId) {
        this.logisticId = logisticId;
    }

    public int getPackagingGrams() {
        return packagingGrams;
    }

    public void setPackagingGrams(int packagingGrams) {
        this.packagingGrams = packagingGrams;
    }

    public long getPartnerId() {
        return partnerId;
    }

    public void setPartnerId(long partnerId) {
        this.partnerId = partnerId;
    }

    public String getPartnerKey() {
        return partnerKey;
    }

    public void setPartnerKey(String partnerKey) {
        this.partnerKey = partnerKey;
    }

    public long getShopId() {
        return shopId;
    }

    public void setShopId(long shopId) {
        this.shopId = shopId;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public String getApiBaseUrl() {
        return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = apiBaseUrl;
    }

    public boolean isSyncEnabled() {
        return syncEnabled;
    }

    public void setSyncEnabled(boolean syncEnabled) {
        this.syncEnabled = syncEnabled;
    }

    public String getPushCallbackUrl() {
        return pushCallbackUrl;
    }

    public void setPushCallbackUrl(String pushCallbackUrl) {
        this.pushCallbackUrl = pushCallbackUrl;
    }
}
