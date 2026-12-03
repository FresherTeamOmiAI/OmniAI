package com.omniai.sim.tiktok.review;

import com.omniai.sim.tiktok.SimTestSupport;
import com.omniai.sim.tiktok.product.ProductCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-55.2: simulator tạo đánh giá (POST /sim/reviews) và trả qua GET /product/202309/reviews (API riêng của simulator,
 * không phải TikTok) đúng hình dạng hub T-55.3 đọc: {reviews[{review_id, product_id, sku_id, order_id, rating,
 * content, buyer_nickname, create_time}], next_page_token}, mới trước.
 */
class ReviewTest extends SimTestSupport {

    private static final String WAREHOUSE = "7494049642642500001";
    private String token;
    private String productId;
    private String skuId;
    private final String sellerSku = "REV-" + System.nanoTime();

    @Autowired
    ProductCatalog catalog;

    @BeforeEach
    void setUpProduct() throws Exception {
        token = accessToken();
        String image = catalog.upload(new byte[]{1, 2, 3}, "MAIN_IMAGE").uri();
        String body = """
                {"title":"Serum dịu da","description":"<p>Mỏng nhẹ</p>","category_id":"601450",
                 "main_images":[{"uri":"%s"}],
                 "skus":[{"seller_sku":"%s","price":{"amount":"199000","currency":"VND"},
                          "inventory":[{"warehouse_id":"%s","quantity":20}]}],
                 "package_weight":{"value":"100","unit":"GRAM"}}
                """.formatted(image, sellerSku, WAREHOUSE);
        JsonNode r = signed("POST", "/product/202309/products", Map.of(), body, token);
        productId = r.at("/data/product_id").asString();
        skuId = r.at("/data/skus/0/id").asString();
    }

    private int postStatus(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private JsonNode reviews(Map<String, String> params) throws Exception {
        return get("/product/202309/reviews", params, token);
    }

    @Test
    void reviewFromAnOrderCarriesSkuOrderAndBuyerAndIsReadableBySignedApi() throws Exception {
        JsonNode order = post("/sim/orders", """
                {"buyer_user_id":"b-rev","items":[{"seller_sku":"%s","quantity":1}],"status":"AWAITING_SHIPMENT"}
                """.formatted(sellerSku));
        String orderId = order.get("id").asString();

        JsonNode created = post("/sim/reviews", """
                {"product_id":"%s","order_id":"%s","rating":5,"content":"Dùng thích lắm"}
                """.formatted(productId, orderId));
        assertThat(created.get("sku_id").asString()).isEqualTo(skuId);
        assertThat(created.get("order_id").asString()).isEqualTo(orderId);
        assertThat(created.get("buyer_nickname").asString()).isNotBlank();

        JsonNode page = reviews(Map.of("product_id", productId, "page_size", "10"));
        assertThat(page.get("code").asInt()).isZero();
        JsonNode review = page.at("/data/reviews/0");
        JsonNode fixture = json.readTree(new java.io.File("../../shared/channel-fixtures/tiktok/list-reviews.response.json"));
        assertThat(review.propertyNames()).containsExactlyInAnyOrderElementsOf(
                fixture.at("/data/reviews/0").propertyNames());
        assertThat(page.get("data").propertyNames()).containsExactlyInAnyOrderElementsOf(fixture.get("data").propertyNames());
        assertThat(review.get("rating").asInt()).isEqualTo(5);
        assertThat(review.get("content").asString()).isEqualTo("Dùng thích lắm");
        assertThat(review.get("create_time").asLong()).isPositive();
        assertThat(page.at("/data/next_page_token").asString()).isEmpty();
    }

    @Test
    void newestFirstWithPageTokens() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            ids.add(post("/sim/reviews", """
                    {"product_id":"%s","rating":%d,"content":"Đánh giá %d"}
                    """.formatted(productId, i, i)).get("review_id").asString());
        }
        List<String> seen = new ArrayList<>();
        String tokenParam = null;
        do {
            Map<String, String> params = new java.util.HashMap<>(Map.of("product_id", productId, "page_size", "2"));
            if (tokenParam != null) {
                params.put("page_token", tokenParam);
            }
            JsonNode page = reviews(params);
            page.at("/data/reviews").forEach(r -> seen.add(r.get("review_id").asString()));
            tokenParam = page.at("/data/next_page_token").asString();
        } while (!tokenParam.isEmpty());

        assertThat(seen).containsExactlyElementsOf(ids.reversed());
        assertThat(getJson("/sim/reviews")).hasSize(5);
    }

    @Test
    void rejectsBadInputAndResetClears() throws Exception {
        assertThat(postStatus("/sim/reviews", "{\"product_id\":\"" + productId + "\",\"rating\":6}")).isEqualTo(400);
        assertThat(postStatus("/sim/reviews", "{\"product_id\":\"1\",\"rating\":4}")).isEqualTo(400);
        assertThat(postStatus("/sim/reviews", "{\"product_id\":\"" + productId + "\",\"order_id\":\"999\",\"rating\":4}"))
                .isEqualTo(400);

        assertThat(reviews(Map.of("product_id", productId, "page_size", "51")).get("code").asInt()).isEqualTo(36009004);
        assertThat(reviews(Map.of("product_id", "1", "page_size", "10")).get("code").asInt()).isEqualTo(12052260);
        assertThat(reviews(Map.of("product_id", productId, "page_token", "xx")).get("code").asInt()).isEqualTo(36009004);

        post("/sim/reviews", "{\"product_id\":\"" + productId + "\",\"rating\":3}");
        post("/sim/reset", "{}");
        assertThat(getJson("/sim/reviews")).isEmpty();
    }

    @Test
    void requiresAccessToken() throws Exception {
        JsonNode r = signed("GET", "/product/202309/reviews", Map.of("product_id", productId), null, null);
        assertThat(r.get("code").asInt()).isNotZero();
    }
}
