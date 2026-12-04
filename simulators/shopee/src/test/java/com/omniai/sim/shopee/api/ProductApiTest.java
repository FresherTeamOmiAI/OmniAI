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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tạo sản phẩm trên simulator (T-49.2): upload_image, add_item, update_item, unlist_item, get_item_base_info. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ProductApiTest {

    /** Header PNG 1x1 đủ để nhận dạng định dạng. */
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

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
    void addItemCreatesItemWithPriceStockAndImages() throws Exception {
        String imageId = upload(PNG);
        String webpId = upload(WEBP);
        mvc.perform(get("/sim/media/" + imageId))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(PNG));

        JsonNode created = call(post(OpenApiController.ADD_ITEM_PATH), OpenApiController.ADD_ITEM_PATH, """
                {"original_price":289000,"description":"Serum dịu da.\\nThương hiệu: CeraVe","item_name":"Serum CeraVe",
                 "item_sku":"CERA-SER-01","seller_stock":[{"stock":15}],"weight":0.18,"category_id":100664,
                 "image":{"image_id_list":["%s","%s"]},"brand":{"brand_id":0,"original_brand_name":"CeraVe"},
                 "logistic_info":[{"logistic_id":50011,"enabled":true}],"item_status":"NORMAL"}
                """.formatted(imageId, webpId));
        assertThat(created.path("error").asString()).isEmpty();
        long itemId = created.path("response").path("item_id").asLong();
        assertThat(itemId).isEqualTo(880_000_001L);
        assertThat(created.path("response").path("item_status").asString()).isEqualTo("NORMAL");
        assertThat(created.path("response").path("image").path("image_url_list").get(0).asString())
                .endsWith("/sim/media/" + imageId);

        // Giá, tồn của item mới nằm đúng chỗ update_price / update_stock ghi.
        mvc.perform(get("/api/simulator/shopee/items/" + itemId))
                .andExpect(jsonPath("$.original_price").value(289000))
                .andExpect(jsonPath("$.stock").value(15));

        JsonNode info = call(get(OpenApiController.ITEM_BASE_INFO_PATH).param("item_id_list", itemId + ",999"),
                OpenApiController.ITEM_BASE_INFO_PATH, null);
        JsonNode item = info.path("response").path("item_list");
        assertThat(item.size()).isEqualTo(1);
        assertThat(item.get(0).path("item_name").asString()).isEqualTo("Serum CeraVe");
        assertThat(item.get(0).path("item_sku").asString()).isEqualTo("CERA-SER-01");
        assertThat(item.get(0).path("category_id").asLong()).isEqualTo(100664L);
        assertThat(item.get(0).path("brand").path("original_brand_name").asString()).isEqualTo("CeraVe");
        assertThat(item.get(0).path("weight").asString()).isEqualTo("0.180");
        assertThat(item.get(0).path("price_info").get(0).path("original_price").asLong()).isEqualTo(289000);
        assertThat(item.get(0).path("image").path("image_id_list").size()).isEqualTo(2);

        // Item mới hiện trên tab Sản phẩm của /ui.
        assertThat(store.items()).anySatisfy(v -> assertThat(v.itemId()).isEqualTo(itemId));
    }

    @Test
    void addItemValidatesFields() throws Exception {
        String imageId = upload(PNG);
        String base = """
                {"original_price":%s,"description":"Mô tả","item_name":"%s","seller_stock":[{"stock":1}],"weight":0.1,
                 "category_id":1,"image":{"image_id_list":["%s"]},"logistic_info":[{"logistic_id":1,"enabled":true}]}
                """;
        assertError(OpenApiController.ADD_ITEM_PATH, base.formatted("1000.5", "Tên", imageId), "error_invalid_price");
        assertError(OpenApiController.ADD_ITEM_PATH, base.formatted("0", "Tên", imageId), "error_invalid_price");
        assertError(OpenApiController.ADD_ITEM_PATH, base.formatted("1000", "x".repeat(121), imageId),
                "product.error_item_name_length");
        assertError(OpenApiController.ADD_ITEM_PATH, base.formatted("1000", "Tên", "khong-co"),
                "product.error_image_not_found");
        assertError(OpenApiController.ADD_ITEM_PATH, """
                {"original_price":1000,"description":"d","item_name":"Tên","seller_stock":[{"stock":1}],"weight":0.1,
                 "category_id":1,"image":{"image_id_list":["%s"]}}
                """.formatted(imageId), "error_param");
        assertError(OpenApiController.ADD_ITEM_PATH, """
                {"original_price":1000,"item_name":"Tên","seller_stock":[{"stock":1}],"weight":0.1,"category_id":1,
                 "image":{"image_id_list":["%s"]},"logistic_info":[{"logistic_id":1,"enabled":true}]}
                """.formatted(imageId), "error_param");
        assertThat(store.items()).isEmpty();

        mvc.perform(signed(multipart(OpenApiController.UPLOAD_IMAGE_PATH)
                        .file(new MockMultipartFile("image", "a.gif", "image/gif", "GIF89a".getBytes())),
                        OpenApiController.UPLOAD_IMAGE_PATH, null))
                .andExpect(jsonPath("$.error").value("error_invalid_image"));
        mvc.perform(signed(multipart(OpenApiController.UPLOAD_IMAGE_PATH)
                        .file(new MockMultipartFile("image", "a.png", "image/png", PNG)),
                        OpenApiController.UPLOAD_IMAGE_PATH, "bad-sign"))
                .andExpect(jsonPath("$.error").value("error_sign"));
    }

    @Test
    void updateItemChangesOnlyGivenFieldsAndUnlistTogglesStatus() throws Exception {
        String first = upload(PNG);
        String second = upload(WEBP);
        long itemId = call(post(OpenApiController.ADD_ITEM_PATH), OpenApiController.ADD_ITEM_PATH, """
                {"original_price":100000,"description":"Cũ","item_name":"Tên cũ","item_sku":"SKU-1",
                 "seller_stock":[{"stock":3}],"weight":0.2,"category_id":5,"image":{"image_id_list":["%s"]},
                 "logistic_info":[{"logistic_id":1,"enabled":true}]}
                """.formatted(first)).path("response").path("item_id").asLong();

        JsonNode updated = call(post(OpenApiController.UPDATE_ITEM_PATH), OpenApiController.UPDATE_ITEM_PATH, """
                {"item_id":%d,"item_name":"Tên mới","image":{"image_id_list":["%s","%s"]}}
                """.formatted(itemId, second, first));
        assertThat(updated.path("error").asString()).isEmpty();
        JsonNode item = updated.path("response");
        assertThat(item.path("item_name").asString()).isEqualTo("Tên mới");
        assertThat(item.path("description").asString()).isEqualTo("Cũ");
        assertThat(item.path("category_id").asLong()).isEqualTo(5);
        assertThat(item.path("image").path("image_id_list").get(0).asString()).isEqualTo(second);

        assertError(OpenApiController.UPDATE_ITEM_PATH, "{\"item_id\":%d,\"original_price\":1}".formatted(itemId),
                "error_param");
        assertError(OpenApiController.UPDATE_ITEM_PATH, "{\"item_id\":123,\"item_name\":\"x\"}", "error_item_not_found");

        JsonNode unlisted = call(post(OpenApiController.UNLIST_ITEM_PATH), OpenApiController.UNLIST_ITEM_PATH, """
                {"item_list":[{"item_id":%d,"unlist":true},{"item_id":123,"unlist":true}]}
                """.formatted(itemId));
        assertThat(unlisted.path("response").path("success_list").get(0).path("unlist").asBoolean()).isTrue();
        assertThat(unlisted.path("response").path("failure_list").get(0).path("item_id").asLong()).isEqualTo(123);
        assertThat(itemStatus(itemId)).isEqualTo("UNLIST");

        call(post(OpenApiController.UNLIST_ITEM_PATH), OpenApiController.UNLIST_ITEM_PATH,
                "{\"item_list\":[{\"item_id\":%d,\"unlist\":false}]}".formatted(itemId));
        assertThat(itemStatus(itemId)).isEqualTo("NORMAL");

        // Sàn đã khoá thì shop không sửa, không hiện lại được.
        store.setItemStatus(shopee.shopId(), itemId, "BANNED");
        assertError(OpenApiController.UPDATE_ITEM_PATH, "{\"item_id\":%d,\"item_name\":\"x\"}".formatted(itemId),
                "product.error_item_status");
        JsonNode banned = call(post(OpenApiController.UNLIST_ITEM_PATH), OpenApiController.UNLIST_ITEM_PATH,
                "{\"item_list\":[{\"item_id\":%d,\"unlist\":false}]}".formatted(itemId));
        assertThat(banned.path("response").path("failure_list").size()).isEqualTo(1);
        assertThat(itemStatus(itemId)).isEqualTo("BANNED");
    }

    private String itemStatus(long itemId) {
        return store.itemDetail(shopee.shopId(), itemId).orElseThrow().itemStatus();
    }

    private String upload(byte[] data) throws Exception {
        String raw = mvc.perform(signed(multipart(OpenApiController.UPLOAD_IMAGE_PATH)
                                .file(new MockMultipartFile("image", "a.png", "image/png", data)),
                        OpenApiController.UPLOAD_IMAGE_PATH, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(raw).path("response").path("image_info").path("image_id").asString();
    }

    private void assertError(String path, String body, String error) throws Exception {
        assertThat(call(post(path), path, body).path("error").asString()).isEqualTo(error);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String path, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String raw = mvc.perform(signed(request, path, null)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(raw);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B signed(B request, String path, String signOverride) {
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
