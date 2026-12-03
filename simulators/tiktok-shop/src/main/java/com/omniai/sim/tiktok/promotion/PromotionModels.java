package com.omniai.sim.tiktok.promotion;

import java.util.List;

/**
 * DTO nhóm Promotion theo docv2 (Create/Update/Get/Search Activity 202309, Update/Remove Activity Products,
 * Deactivate; docs/channel-api/tiktok-dto.md mục Promotion). Simulator chỉ hỗ trợ giảm giá theo sản phẩm
 * ({@code FLASHSALE}, {@code FIXED_PRICE}, {@code DIRECT_DISCOUNT}); loại khác bị từ chối {@code 17029001}.
 * Tiền là chuỗi số VND, thời gian là Unix giây.
 */
public final class PromotionModels {

    private PromotionModels() {
    }

    public static final List<String> SUPPORTED_TYPES = List.of("FLASHSALE", "FIXED_PRICE", "DIRECT_DISCOUNT");

    /** Body của Create (202309) và Update Activity. */
    public record ActivityRequest(String title, String activityType, String productLevel, String durationType,
                                  Long beginTime, Long endTime) {
    }

    /** data của Create / Update Activity. */
    public record ActivityResult(String activityId, String title, String status, long createTime, long updateTime) {
    }

    public record SkuPrice(String id, String activityPriceAmount, String discount, Integer quantityLimit,
                           Integer quantityPerUser) {
    }

    public record ProductPrice(String id, String activityPriceAmount, String discount, Integer quantityLimit,
                               Integer quantityPerUser, List<SkuPrice> skus) {
    }

    /** Body của Update Activity Products. */
    public record ProductsRequest(List<ProductPrice> products) {
    }

    /** Body của Remove Activity Products. */
    public record RemoveRequest(List<String> productIds, List<String> skuIds) {
    }

    /** data của Update / Remove Activity Products. */
    public record ProductsResult(String activityId, String title, String status, long updateTime, int totalCount) {
    }

    /** data của Deactivate. */
    public record DeactivateResult(String activityId, String title, String status, long updateTime) {
    }

    // ---------- trạng thái simulator giữ ----------

    public record StoredSkuPrice(String productId, String skuId, String sellerSku, String activityPriceAmount) {
    }

    /** Get Activity (rút gọn): products phẳng theo SKU. {@code status} tính lúc đọc. */
    public record Activity(String activityId, String title, String activityType, String productLevel, long beginTime,
                           long endTime, String status, long createTime, long updateTime,
                           List<StoredSkuPrice> products) {
    }

    /** Body của Search Activities. */
    public record SearchRequest(String status, String activityTitle, Integer pageSize, String pageToken) {
    }

    public record SearchResult(List<Activity> activities, int totalCount, String nextPageToken) {
    }
}
