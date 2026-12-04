package com.omniai.sim.shopee.api;

import com.omniai.sim.shopee.SimProperties;
import com.omniai.sim.shopee.TestcontainersConfig;
import com.omniai.sim.shopee.common.ShopeeSign;
import com.omniai.sim.shopee.store.ShopeeStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Khuyến mãi trên simulator (T-52.2): voucher {@code v2.voucher.*}, giảm giá sản phẩm {@code v2.discount.*}. */
@SpringBootTest(properties = "sim.review.delay=1h")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class PromotionApiTest {

    private static final long HOUR = 3_600;

    @Autowired
    MockMvc mvc;
    @Autowired
    SimProperties shopee;
    @Autowired
    ShopeeStore store;
    @Autowired
    JsonMapper json;

    @BeforeEach
    void emptyShopeeTables() {
        store.reset();
    }

    @Test
    void voucherLifecycleFollowsStatus() throws Exception {
        long now = Instant.now().getEpochSecond();
        JsonNode created = call(OpenApiController.ADD_VOUCHER_PATH, """
                {"voucher_name":"Giảm 20k","voucher_code":"OMNI20K","start_time":%d,"end_time":%d,"voucher_type":1,
                 "reward_type":1,"usage_quantity":100,"min_basket_price":200000,"discount_amount":20000}
                """.formatted(now + HOUR, now + 3 * HOUR));
        assertThat(created.path("error").asString()).isEmpty();
        long voucherId = created.path("response").path("voucher_id").asLong();
        assertThat(voucherId).isEqualTo(70_000_001L);

        JsonNode got = fetch(OpenApiController.GET_VOUCHER_PATH, "voucher_id", voucherId).path("response");
        assertThat(got.path("status").asString()).isEqualTo("upcoming");
        assertThat(got.path("discount_amount").asLong()).isEqualTo(20_000);

        // Mã trùng, giảm lớn hơn đơn tối thiểu, loại chưa hỗ trợ, thời gian sai.
        String base = """
                {"voucher_name":"x","voucher_code":"%s","start_time":%d,"end_time":%d,"voucher_type":1,"reward_type":%d,
                 "usage_quantity":10,"min_basket_price":%d,"discount_amount":10000}
                """;
        assertError(OpenApiController.ADD_VOUCHER_PATH, base.formatted("OMNI20K", now + HOUR, now + 2 * HOUR, 1, 0),
                "voucher.error_code_duplicate");
        assertError(OpenApiController.ADD_VOUCHER_PATH, base.formatted("A1", now + HOUR, now + 2 * HOUR, 1, 5000),
                "voucher.error_discount_amount");
        assertError(OpenApiController.ADD_VOUCHER_PATH, base.formatted("A1", now + HOUR, now + 2 * HOUR, 2, 0),
                "voucher.error_reward_type");
        assertError(OpenApiController.ADD_VOUCHER_PATH, base.formatted("A1", now - 3 * HOUR, now + 2 * HOUR, 1, 0),
                "voucher.error_start_time");
        assertError(OpenApiController.ADD_VOUCHER_PATH, base.formatted("a b", now + HOUR, now + 2 * HOUR, 1, 0),
                "voucher.error_voucher_code");

        // Sắp chạy: sửa được mọi thứ, end_voucher thì sai trạng thái, delete được.
        assertThat(call(OpenApiController.UPDATE_VOUCHER_PATH, """
                {"voucher_id":%d,"voucher_name":"Giảm 30k","discount_amount":30000}
                """.formatted(voucherId)).path("error").asString()).isEmpty();
        assertThat(fetch(OpenApiController.GET_VOUCHER_PATH, "voucher_id", voucherId).path("response")
                .path("voucher_name").asString()).isEqualTo("Giảm 30k");
        assertError(OpenApiController.END_VOUCHER_PATH, "{\"voucher_id\":%d}".formatted(voucherId), "voucher.error_status");

        // Đang chạy (dời giờ trong DB): không đổi start_time, end_voucher → expired.
        store.jdbc().update("UPDATE tbl_shopee_voucher SET start_time = ? WHERE voucher_id = ?", now - 60, voucherId);
        assertError(OpenApiController.UPDATE_VOUCHER_PATH,
                "{\"voucher_id\":%d,\"start_time\":%d}".formatted(voucherId, now + HOUR), "voucher.error_ongoing_update");
        assertThat(call(OpenApiController.UPDATE_VOUCHER_PATH,
                "{\"voucher_id\":%d,\"end_time\":%d}".formatted(voucherId, now + 5 * HOUR)).path("error").asString()).isEmpty();
        assertError(OpenApiController.DELETE_VOUCHER_PATH, "{\"voucher_id\":%d}".formatted(voucherId), "voucher.error_status");
        call(OpenApiController.END_VOUCHER_PATH, "{\"voucher_id\":%d}".formatted(voucherId));
        assertThat(fetch(OpenApiController.GET_VOUCHER_PATH, "voucher_id", voucherId).path("response")
                .path("status").asString()).isEqualTo("expired");
        assertError(OpenApiController.UPDATE_VOUCHER_PATH,
                "{\"voucher_id\":%d,\"voucher_name\":\"y\"}".formatted(voucherId), "voucher.error_status");

        // Hết hạn thì mã dùng lại được; voucher sắp chạy xoá xong thì get báo không có.
        long second = call(OpenApiController.ADD_VOUCHER_PATH, base.formatted("OMNI20K", now + HOUR, now + 2 * HOUR, 1, 0))
                .path("response").path("voucher_id").asLong();
        call(OpenApiController.DELETE_VOUCHER_PATH, "{\"voucher_id\":%d}".formatted(second));
        assertThat(fetch(OpenApiController.GET_VOUCHER_PATH, "voucher_id", second).path("error").asString())
                .isEqualTo("voucher.error_not_found");
    }

    @Test
    void discountItemsArePricedBelowOriginalAndNotInTwoDiscounts() throws Exception {
        long now = Instant.now().getEpochSecond();
        long item = item(250_000);
        long other = item(100_000);
        assertError(OpenApiController.ADD_DISCOUNT_PATH, """
                {"discount_name":"Ngắn","start_time":%d,"end_time":%d}
                """.formatted(now + 60, now + 600), "discount.error_time_range");
        long discountId = call(OpenApiController.ADD_DISCOUNT_PATH, """
                {"discount_name":"Flash 12.12","start_time":%d,"end_time":%d}
                """.formatted(now + HOUR, now + 3 * HOUR)).path("response").path("discount_id").asLong();
        assertThat(discountId).isEqualTo(60_000_001L);

        JsonNode added = call(OpenApiController.ADD_DISCOUNT_ITEM_PATH, """
                {"discount_id":%d,"item_list":[{"item_id":%d,"item_promotion_price":199000,"purchase_limit":2},
                  {"item_id":%d,"item_promotion_price":100000},{"item_id":12345,"item_promotion_price":1000}]}
                """.formatted(discountId, item, other)).path("response");
        assertThat(added.path("count").asInt()).isEqualTo(1);
        assertThat(added.path("error_list").size()).isEqualTo(2);

        JsonNode got = fetch(OpenApiController.GET_DISCOUNT_PATH, "discount_id", discountId).path("response");
        assertThat(got.path("status").asString()).isEqualTo("upcoming");
        assertThat(got.path("item_list").size()).isEqualTo(1);
        assertThat(got.path("item_list").get(0).path("item_promotion_price").asLong()).isEqualTo(199_000);
        assertThat(got.path("item_list").get(0).path("item_original_price").asLong()).isEqualTo(250_000);
        assertThat(got.path("item_list").get(0).path("purchase_limit").asInt()).isEqualTo(2);

        // Cùng item, discount khác trùng giờ → error_list.
        long second = call(OpenApiController.ADD_DISCOUNT_PATH, """
                {"discount_name":"Trùng giờ","start_time":%d,"end_time":%d}
                """.formatted(now + 2 * HOUR, now + 4 * HOUR)).path("response").path("discount_id").asLong();
        assertThat(call(OpenApiController.ADD_DISCOUNT_ITEM_PATH, """
                {"discount_id":%d,"item_list":[{"item_id":%d,"item_promotion_price":150000}]}
                """.formatted(second, item)).path("response").path("error_list").get(0).path("fail_message").asString())
                .contains(Long.toString(discountId));

        // Sửa giá, bỏ item, sửa giờ, end/delete theo trạng thái.
        call(OpenApiController.UPDATE_DISCOUNT_ITEM_PATH, """
                {"discount_id":%d,"item_list":[{"item_id":%d,"item_promotion_price":189000}]}
                """.formatted(discountId, item));
        assertThat(fetch(OpenApiController.GET_DISCOUNT_PATH, "discount_id", discountId).path("response")
                .path("item_list").get(0).path("item_promotion_price").asLong()).isEqualTo(189_000);
        call(OpenApiController.UPDATE_DISCOUNT_PATH, "{\"discount_id\":%d,\"discount_name\":\"Flash 12.12 mới\"}"
                .formatted(discountId));
        assertError(OpenApiController.END_DISCOUNT_PATH, "{\"discount_id\":%d}".formatted(discountId), "discount.error_status");
        call(OpenApiController.DELETE_DISCOUNT_ITEM_PATH, "{\"discount_id\":%d,\"item_id\":%d}".formatted(discountId, item));
        assertThat(fetch(OpenApiController.GET_DISCOUNT_PATH, "discount_id", discountId).path("response")
                .path("item_list").size()).isZero();

        store.jdbc().update("UPDATE tbl_shopee_discount SET start_time = ? WHERE discount_id = ?", now - 60, discountId);
        assertError(OpenApiController.UPDATE_DISCOUNT_PATH,
                "{\"discount_id\":%d,\"start_time\":%d}".formatted(discountId, now + HOUR), "discount.error_ongoing_update");
        assertError(OpenApiController.DELETE_DISCOUNT_PATH, "{\"discount_id\":%d}".formatted(discountId), "discount.error_status");
        call(OpenApiController.END_DISCOUNT_PATH, "{\"discount_id\":%d}".formatted(discountId));
        assertThat(fetch(OpenApiController.GET_DISCOUNT_PATH, "discount_id", discountId).path("response")
                .path("status").asString()).isEqualTo("expired");
        call(OpenApiController.DELETE_DISCOUNT_PATH, "{\"discount_id\":%d}".formatted(second));
        assertThat(fetch(OpenApiController.GET_DISCOUNT_PATH, "discount_id", second).path("error").asString())
                .isEqualTo("discount.error_not_found");

        String ui = mvc.perform(get("/sim/ui/promotions")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(json.readTree(ui).path("discounts").size()).isEqualTo(1);
    }

    @Test
    void promotionApisCheckSign() throws Exception {
        String raw = mvc.perform(signed(post(OpenApiController.ADD_DISCOUNT_PATH), OpenApiController.ADD_DISCOUNT_PATH, "x")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(raw).path("error").asString()).isEqualTo("error_sign");
    }

    private long item(long price) throws Exception {
        long itemId = store.createItem(shopee.shopId(), new ShopeeStore.ItemContent("SKU", "Kem", "Mô tả", 1L, "",
                java.math.BigDecimal.ONE, java.util.List.of()), "NORMAL", price, 10);
        store.setItemStatus(shopee.shopId(), itemId, "NORMAL");
        return itemId;
    }

    private void assertError(String path, String body, String error) throws Exception {
        assertThat(call(path, body).path("error").asString()).isEqualTo(error);
    }

    private JsonNode call(String path, String body) throws Exception {
        String raw = mvc.perform(signed(post(path), path, null).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(raw);
    }

    private JsonNode fetch(String path, String param, long value) throws Exception {
        String raw = mvc.perform(signed(get(path)
                        .param(param, Long.toString(value)), path, null))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(raw);
    }

    private MockHttpServletRequestBuilder signed(MockHttpServletRequestBuilder request, String path, String signOverride) {
        long timestamp = Instant.now().getEpochSecond();
        String sign = signOverride != null ? signOverride : ShopeeSign.api(
                Long.toString(shopee.partnerId()), path, timestamp, shopee.accessToken(),
                Long.toString(shopee.shopId()), shopee.partnerKey());
        return request
                .param("partner_id", Long.toString(shopee.partnerId()))
                .param("timestamp", Long.toString(timestamp))
                .param("access_token", shopee.accessToken())
                .param("shop_id", Long.toString(shopee.shopId()))
                .param("sign", sign);
    }
}
