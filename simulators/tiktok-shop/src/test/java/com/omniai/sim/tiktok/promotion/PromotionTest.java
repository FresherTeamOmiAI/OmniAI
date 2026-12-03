package com.omniai.sim.tiktok.promotion;

import com.omniai.sim.tiktok.SimTestSupport;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.product.ProductModels;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Nhóm Promotion (T-52.3): tạo activity, gắn giá SKU, sửa, gỡ, tắt; luật và mã lỗi theo docv2. */
class PromotionTest extends SimTestSupport {

    @Autowired
    ProductCatalog catalog;

    private String token;
    private String productId;
    private String skuId;

    @BeforeEach
    void seed() throws Exception {
        token = accessToken();
        String uri = catalog.upload(new byte[]{1, 2, 3}, "MAIN_IMAGE").uri();
        ProductModels.ProductResponse created = catalog.create(new ProductModels.ProductRequest(
                "CeraVe Serum", "<p>Serum</p>", "601450", null, List.of(new ProductModels.Image(uri)),
                List.of(new ProductModels.Sku(null, "CERA-SER-01", new ProductModels.Price("289000", "VND"),
                        List.of(new ProductModels.Inventory("7494049642642500001", 5)))),
                new ProductModels.Weight("130", "GRAM"), null, "LISTING", null));
        productId = created.productId();
        skuId = created.skus().getFirst().id();
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    private JsonNode create(String title, long begin, long end) throws Exception {
        return signed("POST", "/promotion/202309/activities", Map.of(), json.writeValueAsString(Map.of(
                "title", title, "activity_type", "FLASHSALE", "product_level", "VARIATION",
                "begin_time", begin, "end_time", end)), token);
    }

    private JsonNode setPrice(String activityId, String price) throws Exception {
        return signed("PUT", "/promotion/202309/activities/" + activityId + "/products", Map.of(),
                json.writeValueAsString(Map.of("products", List.of(Map.of("id", productId, "quantity_limit", -1,
                        "quantity_per_user", -1, "skus", List.of(Map.of("id", skuId, "activity_price_amount", price,
                                "quantity_limit", -1, "quantity_per_user", -1)))))), token);
    }

    @Test
    void createFlashSaleThenAttachSkuPriceAndRead() throws Exception {
        JsonNode created = create("Flash sale 12.12", now() + 60, now() + 3600);
        assertThat(created.get("code").asInt()).isZero();
        String id = created.at("/data/activity_id").asString();
        assertThat(created.at("/data/status").asString()).isEqualTo("NOT_START");

        JsonNode products = setPrice(id, "199000");
        assertThat(products.get("code").asInt()).isZero();
        assertThat(products.at("/data/total_count").asInt()).isEqualTo(1);

        JsonNode got = get("/promotion/202309/activities/" + id, Map.of(), token);
        assertThat(got.at("/data/products/0/seller_sku").asString()).isEqualTo("CERA-SER-01");
        assertThat(got.at("/data/products/0/activity_price_amount").asString()).isEqualTo("199000");
        assertThat(getJson("/sim/promotions").get(0).get("activity_id").asString()).isEqualTo(id);
    }

    @Test
    void docv2RulesAreEnforced() throws Exception {
        String id = create("Sale A", now() + 60, now() + 3600).at("/data/activity_id").asString();
        assertThat(create("Sale A", now() + 60, now() + 3600).get("code").asInt()).isEqualTo(17029004);
        assertThat(create("Sale B", now() - 3600, now() + 3600).get("code").asInt()).isEqualTo(17029005);
        assertThat(create("x".repeat(51), now() + 60, now() + 3600).get("code").asInt()).isEqualTo(17029002);
        assertThat(setPrice(id, "300000").get("code").asInt()).isEqualTo(17029034);

        assertThat(setPrice(id, "199000").get("code").asInt()).isZero();
        String other = create("Sale C", now() + 120, now() + 7200).at("/data/activity_id").asString();
        assertThat(setPrice(other, "189000").get("code").asInt()).isEqualTo(17029022);
        assertThat(get("/promotion/202309/activities/999", Map.of(), token).get("code").asInt()).isEqualTo(17029009);
    }

    @Test
    void updateRemoveAndDeactivate() throws Exception {
        String id = create("Sale D", now() + 60, now() + 3600).at("/data/activity_id").asString();
        setPrice(id, "199000");

        JsonNode updated = signed("PUT", "/promotion/202309/activities/" + id, Map.of(),
                json.writeValueAsString(Map.of("title", "Sale D2", "begin_time", now() + 60, "end_time", now() + 7200)), token);
        assertThat(updated.at("/data/title").asString()).isEqualTo("Sale D2");

        JsonNode removed = signed("DELETE", "/promotion/202309/activities/" + id + "/products", Map.of(),
                json.writeValueAsString(Map.of("sku_ids", List.of(skuId))), token);
        assertThat(removed.at("/data/total_count").asInt()).isEqualTo(1);

        JsonNode off = signed("POST", "/promotion/202309/activities/" + id + "/deactivate", Map.of(), null, token);
        assertThat(off.at("/data/status").asString()).isEqualTo("DEACTIVATED");
        assertThat(signed("POST", "/promotion/202309/activities/" + id + "/deactivate", Map.of(), null, token)
                .get("code").asInt()).isEqualTo(17029010);
        assertThat(setPrice(id, "199000").get("code").asInt()).isEqualTo(17029010);
    }

    @Test
    void searchNeedsInfoScopeAndFiltersByStatus() throws Exception {
        create("Sale E", now() + 60, now() + 3600);
        JsonNode found = signed("POST", "/promotion/202309/activities/search", Map.of(),
                "{\"status\":\"NOT_START\",\"page_size\":10}", token);
        assertThat(found.at("/data/total_count").asInt()).isEqualTo(1);
        assertThat(signed("POST", "/promotion/202309/activities", Map.of(), "{}", null).get("code").asInt()).isNotZero();
    }
}
