package com.omniai.sim.tiktok.order;

import com.omniai.sim.tiktok.SimTestSupport;
import com.omniai.sim.tiktok.common.TiktokSigner;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.product.ProductModels;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Nhóm Orders (T-51.2): buyer đặt đơn → giữ hàng, webhook ORDER_STATUS_CHANGE có ký, Get Order List/Detail. */
class OrderTest extends SimTestSupport {

    @Autowired
    ProductCatalog catalog;

    private String token;
    private String productId;

    @BeforeEach
    void seed() throws Exception {
        token = accessToken();
        String uri = catalog.upload(new byte[]{1, 2, 3}, "MAIN_IMAGE").uri();
        ProductModels.ProductResponse created = catalog.create(new ProductModels.ProductRequest(
                "CeraVe Serum", "<p>Serum mỏng nhẹ</p>", "601450", null,
                List.of(new ProductModels.Image(uri)),
                List.of(new ProductModels.Sku(null, "CERA-SER-01", new ProductModels.Price("289000", "VND"),
                        List.of(new ProductModels.Inventory("7494049642642500001", 5)))),
                new ProductModels.Weight("130", "GRAM"), null, "LISTING", null));
        productId = created.productId();
        RECEIVED.clear();
    }

    private JsonNode place(String buyer, int quantity) throws Exception {
        return post("/sim/orders", json.writeValueAsString(Map.of("buyer_user_id", buyer,
                "items", List.of(Map.of("seller_sku", "CERA-SER-01", "quantity", quantity)),
                "buyer_message", "giao giờ hành chính")));
    }

    private int stock() {
        return catalog.get(productId).orElseThrow().skus().getFirst().quantity();
    }

    private JsonNode nextWebhook() throws Exception {
        Received r = RECEIVED.poll(5, TimeUnit.SECONDS);
        assertThat(r).as("webhook").isNotNull();
        assertThat(r.authorization()).isEqualTo(TiktokSigner.signWebhook(APP_KEY, r.body(), APP_SECRET));
        return json.readTree(r.body());
    }

    @Test
    void placeOrderReservesStockAndFiresSignedWebhook() throws Exception {
        JsonNode order = place("buyer-9001", 2);

        assertThat(order.get("status").asString()).isEqualTo("AWAITING_SHIPMENT");
        assertThat(order.get("line_items")).hasSize(2);
        assertThat(order.at("/line_items/0/seller_sku").asString()).isEqualTo("CERA-SER-01");
        assertThat(order.at("/line_items/0/display_status").asString()).isEqualTo("TO_SHIP");
        assertThat(order.at("/payment/total_amount").asString()).isEqualTo("578000");
        assertThat(stock()).isEqualTo(3);

        JsonNode hook = nextWebhook();
        assertThat(hook.get("type").asInt()).isEqualTo(1);
        assertThat(hook.get("shop_id").asString()).isEqualTo(SHOP_ID);
        assertThat(hook.at("/data/order_id").asString()).isEqualTo(order.get("id").asString());
        assertThat(hook.at("/data/order_status").asString()).isEqualTo("AWAITING_SHIPMENT");
    }

    @Test
    void placeOrderWithShippingVoucherAndDueTimeShowsOnOrderPage() throws Exception {
        long due = 1_800_000_000L;
        JsonNode order = post("/sim/orders", json.writeValueAsString(Map.of("buyer_user_id", "lan.nguyen",
                "items", List.of(Map.of("seller_sku", "CERA-SER-01", "quantity", 2)),
                "shipping_fee", 30000, "seller_discount", 50000, "voucher_code", "TTS50K",
                "delivery_due_time", due)));

        assertThat(order.at("/payment/sub_total").asString()).isEqualTo("578000");
        assertThat(order.at("/payment/shipping_fee").asString()).isEqualTo("30000");
        assertThat(order.at("/payment/seller_discount").asString()).isEqualTo("50000");
        assertThat(order.at("/payment/total_amount").asString()).isEqualTo("558000");
        assertThat(order.get("delivery_due_time").asLong()).isEqualTo(due);

        String id = order.get("id").asString();
        JsonNode page = getJson("/sim/orders/" + id);
        assertThat(page.at("/order/id").asString()).isEqualTo(id);
        assertThat(page.get("voucher_code").asString()).isEqualTo("TTS50K");
        assertThat(page.get("order_url").asString()).endsWith("/ui/index.html#order=" + id);
        JsonNode detail = get("/order/202507/orders", Map.of("ids", id), token);
        assertThat(detail.at("/data/orders/0/payment/shipping_fee").asString()).isEqualTo("30000");
        assertThat(detail.at("/data/orders/0/delivery_due_time").asLong()).isEqualTo(due);
    }

    @Test
    void getOrderDetailAndListThroughGateway() throws Exception {
        String a = place("buyer-1", 1).get("id").asString();
        String b = place("buyer-2", 1).get("id").asString();

        JsonNode detail = get("/order/202507/orders", Map.of("ids", a + ",999"), token);
        assertThat(detail.get("code").asInt()).isZero();
        assertThat(detail.at("/data/orders")).hasSize(1);
        assertThat(detail.at("/data/orders/0/user_id").asString()).isEqualTo("buyer-1");
        assertThat(detail.at("/data/orders/0/recipient_address/phone_number").asString()).contains("***");

        JsonNode page1 = signed("POST", "/order/202309/orders/search", Map.of("page_size", "1"),
                "{\"order_status\":\"AWAITING_SHIPMENT\"}", token);
        assertThat(page1.at("/data/total_count").asInt()).isEqualTo(2);
        assertThat(page1.at("/data/orders/0/id").asString()).isIn(a, b);
        String next = page1.at("/data/next_page_token").asString();
        assertThat(next).isNotEmpty();
        JsonNode page2 = signed("POST", "/order/202309/orders/search", Map.of("page_size", "1", "page_token", next),
                "{}", token);
        assertThat(page2.at("/data/orders")).hasSize(1);
        assertThat(page2.at("/data/next_page_token").asString()).isEmpty();
    }

    @Test
    void cancelReleasesStockAndFiresWebhook() throws Exception {
        String id = place("buyer-3", 3).get("id").asString();
        nextWebhook();
        assertThat(stock()).isEqualTo(2);

        JsonNode cancelled = post("/sim/orders/" + id + "/status", "{\"status\":\"CANCELLED\"}");

        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(stock()).isEqualTo(5);
        assertThat(nextWebhook().at("/data/order_status").asString()).isEqualTo("CANCELLED");
        assertThat(post("/sim/orders/" + id + "/status", "{\"status\":\"DELIVERED\"}").get("error").asString())
                .isEqualTo("invalid_request");
    }

    @Test
    void cannotOrderMoreThanStockOrUnknownSku() throws Exception {
        assertThat(place("buyer-4", 6).get("message").asString()).contains("chỉ còn 5");
        assertThat(post("/sim/orders", "{\"buyer_user_id\":\"b\",\"items\":[{\"seller_sku\":\"NOPE\",\"quantity\":1}]}")
                .get("message").asString()).contains("chưa có trên sàn");
        assertThat(stock()).isEqualTo(5);
    }

    @Test
    void shipPackageMovesOrderToAwaitingCollection() throws Exception {
        String id = place("buyer-5", 1).get("id").asString();
        nextWebhook();
        JsonNode detail = get("/order/202507/orders", Map.of("ids", id), token);
        String packageId = detail.at("/data/orders/0/packages/0/id").asString();
        assertThat(packageId).isNotEmpty();

        JsonNode shipped = signed("POST", "/fulfillment/202309/packages/" + packageId + "/ship", Map.of(),
                "{\"handover_method\":\"PICKUP\"}", token);
        assertThat(shipped.get("code").asInt()).isZero();
        assertThat(nextWebhook().at("/data/order_status").asString()).isEqualTo("AWAITING_COLLECTION");
        assertThat(get("/order/202507/orders", Map.of("ids", id), token).at("/data/orders/0/rts_time").asLong()).isPositive();

        assertThat(signed("POST", "/fulfillment/202309/packages/" + packageId + "/ship", Map.of(), "{}", token)
                .get("code").asInt()).isEqualTo(11006013);
        assertThat(signed("POST", "/fulfillment/202309/packages/999/ship", Map.of(), "{}", token)
                .get("code").asInt()).isEqualTo(11001002);
    }

    @Test
    void sellerCancelReleasesStockAndFiresWebhook() throws Exception {
        String id = place("buyer-6", 2).get("id").asString();
        nextWebhook();
        assertThat(stock()).isEqualTo(3);

        JsonNode cancelled = signed("POST", "/return_refund/202309/cancellations", Map.of(),
                "{\"order_id\":\"" + id + "\",\"cancel_reason\":\"seller_cancel_out_of_stock\"}", token);
        assertThat(cancelled.at("/data/cancel_status").asString()).isEqualTo("CANCELLATION_REQUEST_COMPLETE");
        assertThat(stock()).isEqualTo(5);
        assertThat(nextWebhook().at("/data/order_status").asString()).isEqualTo("CANCELLED");
        JsonNode detail = get("/order/202507/orders", Map.of("ids", id), token);
        assertThat(detail.at("/data/orders/0/cancellation_initiator").asString()).isEqualTo("SELLER");

        assertThat(signed("POST", "/return_refund/202309/cancellations", Map.of(),
                "{\"order_id\":\"" + id + "\",\"cancel_reason\":\"seller_cancel_out_of_stock\"}", token)
                .get("code").asInt()).isEqualTo(36009004);
        assertThat(signed("POST", "/return_refund/202309/cancellations", Map.of(),
                "{\"order_id\":\"" + id + "\",\"cancel_reason\":\"bogus\"}", token).get("code").asInt()).isEqualTo(36009004);
    }

    @Test
    void orderApisNeedOrderScopeAndSignature() throws Exception {
        JsonNode noToken = get("/order/202507/orders", Map.of("ids", "1"), null);
        assertThat(noToken.get("code").asInt()).isNotZero();
        JsonNode badIds = get("/order/202507/orders", Map.of(), token);
        assertThat(badIds.get("code").asInt()).isEqualTo(36009004);
    }
}
