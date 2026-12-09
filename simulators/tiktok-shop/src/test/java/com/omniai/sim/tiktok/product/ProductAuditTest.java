package com.omniai.sim.tiktok.product;

import com.omniai.sim.tiktok.SimTestSupport;
import com.omniai.sim.tiktok.common.TiktokSigner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-54.2: simulator tự duyệt sản phẩm theo YAML luật kênh rồi bắn PRODUCT_AUDIT_STATUS_CHANGE (type 35); Get Product
 * trả {@code audit.status} và {@code audit_failed_reasons}. Hình dạng theo docs/channel-api/de-xuat-event-US54-US55.md.
 */
class ProductAuditTest extends SimTestSupport {

    private static final String WAREHOUSE = "7494049642642500001";
    private String token;
    private String image;

    @org.springframework.beans.factory.annotation.Autowired
    ProductCatalog catalog;

    @BeforeEach
    void login() throws Exception {
        token = accessToken();
        image = catalog.upload(new byte[]{1, 2, 3}, "MAIN_IMAGE").uri();
    }

    private String create(String title, String description) throws Exception {
        String body = """
                {"title":"%s","description":"%s","category_id":"601450",
                 "main_images":[{"uri":"%s"}],
                 "skus":[{"seller_sku":"AUD-%d","price":{"amount":"199000","currency":"VND"},
                          "inventory":[{"warehouse_id":"%s","quantity":5}]}],
                 "package_weight":{"value":"100","unit":"GRAM"}}
                """.formatted(title, description, image, System.nanoTime(), WAREHOUSE);
        JsonNode r = signed("POST", "/product/202309/products", Map.of(), body, token);
        assertThat(r.get("code").asInt()).as(r.toString()).isZero();
        return r.at("/data/product_id").asString();
    }

    private JsonNode getProduct(String id) throws Exception {
        JsonNode r = get("/product/202309/products/" + id, Map.of(), token);
        assertThat(r.get("code").asInt()).isZero();
        return r.get("data");
    }

    private int postStatus(String path, String body) throws Exception {
        return http.send(java.net.http.HttpRequest.newBuilder(uri(path)).header("content-type", "application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Webhook type 35 kế tiếp (bỏ các loại khác), kèm kiểm chữ ký. */
    private JsonNode nextAuditEvent() throws Exception {
        while (true) {
            Received r = RECEIVED.poll(5, TimeUnit.SECONDS);
            assertThat(r).as("không nhận được PRODUCT_AUDIT_STATUS_CHANGE").isNotNull();
            JsonNode env = json.readTree(r.body());
            if (env.get("type").asInt() == 35) {
                assertThat(r.authorization()).isEqualTo(TiktokSigner.signWebhook(APP_KEY, r.body(), APP_SECRET));
                return env;
            }
        }
    }

    @Test
    void cleanDescriptionIsApprovedAndHubIsNotified() throws Exception {
        String id = create("Serum cấp ẩm", "<p>Serum mỏng nhẹ, thấm nhanh</p>");
        assertThat(getProduct(id).at("/audit/status").asString()).isEqualTo("AUDITING");

        JsonNode event = nextAuditEvent();
        assertThat(event.at("/data/product_id").asString()).isEqualTo(id);
        assertThat(event.at("/data/status").asString()).isEqualTo("APPROVED");
        assertThat(event.at("/data/update_time").asLong()).isPositive();
        assertThat(event.get("shop_id").asString()).isEqualTo(SHOP_ID);

        JsonNode p = getProduct(id);
        assertThat(p.at("/audit/status").asString()).isEqualTo("APPROVED");
        assertThat(p.get("audit_failed_reasons")).isEmpty();
        assertThat(p.get("status").asString()).isEqualTo("ACTIVATE");
    }

    @Test
    void descriptionWithLinkOrPhoneIsRejectedWithReasonsAndStopsSelling() throws Exception {
        String id = create("Kem chống nắng",
                "<p>Mua rẻ hơn tại https://shop.example.vn, gọi 0912 345 678</p>");

        JsonNode event = nextAuditEvent();
        assertThat(event.at("/data/status").asString()).isEqualTo("FAILED");

        JsonNode p = getProduct(id);
        assertThat(p.at("/audit/status").asString()).isEqualTo("FAILED");
        assertThat(p.get("status").asString()).isEqualTo("FAILED");
        JsonNode reason = p.at("/audit_failed_reasons/0");
        assertThat(reason.get("listing_platform").asString()).isEqualTo("TIKTOK_SHOP");
        assertThat(reason.get("position").asString()).isEqualTo("description");
        assertThat(reason.get("reasons").toString()).contains("link").contains("số điện thoại");
        assertThat(reason.get("suggestions")).isNotEmpty();
    }

    @Test
    void medicalClaimInTitleIsRejectedAndEditingCleanContentIsApprovedAgain() throws Exception {
        String id = create("Serum đặc trị mụn", "<p>Dịu nhẹ</p>");
        assertThat(nextAuditEvent().at("/data/status").asString()).isEqualTo("FAILED");
        assertThat(getProduct(id).at("/audit_failed_reasons/0/position").asString()).isEqualTo("title");

        String edit = """
                {"title":"Serum dịu da","description":"<p>Hỗ trợ cải thiện da mụn</p>","category_id":"601450",
                 "main_images":[{"uri":"%s"}],
                 "skus":[{"seller_sku":"AUD-EDIT","price":{"amount":"199000","currency":"VND"},
                          "inventory":[{"warehouse_id":"%s","quantity":5}]}],
                 "package_weight":{"value":"100","unit":"GRAM"}}
                """.formatted(image, WAREHOUSE);
        assertThat(signed("PUT", "/product/202509/products/" + id, Map.of(), edit, token).get("code").asInt()).isZero();
        assertThat(getProduct(id).at("/audit/status").asString()).isEqualTo("AUDITING");

        assertThat(nextAuditEvent().at("/data/status").asString()).isEqualTo("APPROVED");
        JsonNode p = getProduct(id);
        assertThat(p.get("status").asString()).isEqualTo("ACTIVATE");
        assertThat(p.get("audit_failed_reasons")).isEmpty();
    }

    @Test
    void forcedResultOverridesPendingAuditAndIsSentImmediately() throws Exception {
        String id = create("Serum cấp ẩm", "<p>Sạch</p>");
        JsonNode forced = post("/sim/products/" + id + "/audit",
                "{\"status\":\"FAILED\",\"reasons\":[\"Ảnh chính mờ\"]}");
        assertThat(forced.at("/audit/status").asString()).isEqualTo("FAILED");

        JsonNode event = nextAuditEvent();
        assertThat(event.at("/data/status").asString()).isEqualTo("FAILED");
        // Lượt duyệt tự động (sạch => APPROVED) đã bị huỷ, không ghi đè kết quả ép.
        Thread.sleep(500);
        assertThat(getProduct(id).at("/audit/status").asString()).isEqualTo("FAILED");
        assertThat(getProduct(id).at("/audit_failed_reasons/0/reasons/0").asString()).isEqualTo("Ảnh chính mờ");
        assertThat(RECEIVED.stream().map(r -> json.readTree(r.body()).get("type").asInt())).doesNotContain(35);
    }

    @Test
    void forceRejectsBadStatusAndUnknownProduct() throws Exception {
        assertThat(postStatus("/sim/products/1/audit", "{\"status\":\"MAYBE\"}")).isEqualTo(400);
        assertThat(postStatus("/sim/products/1/audit", "{\"status\":\"APPROVED\"}")).isEqualTo(404);
    }

    @Test
    void rulesComeFromTheSharedChannelPolicyFiles() {
        List<ProductAuditor.Rule> rules = ProductAuditor.loadRules(List.of(
                "../../shared/policies/common.yaml", "../../shared/policies/tiktok.yaml"));
        assertThat(rules).extracting(ProductAuditor.Rule::id)
                .contains("no-medical-claim", "no-external-link", "no-phone", "no-other-channel");
        assertThat(ProductAuditor.loadRules(List.of("khong-co.yaml"))).extracting(ProductAuditor.Rule::id)
                .containsExactlyElementsOf(ProductAuditor.builtIn().stream().map(ProductAuditor.Rule::id).toList());
    }
}
