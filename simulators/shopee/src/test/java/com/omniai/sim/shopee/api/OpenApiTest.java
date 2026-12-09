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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Simulator Shopee (T-50.3, T-51.1). Giá 299000 và tồn 120 là price_shopee, stock của LUMI-SUN-01 trên hub.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class OpenApiTest {

    private static final long ITEM_ID = 1L;
    private static final long HUB_PRICE_SHOPEE = 299_000L;
    private static final int HUB_STOCK = 120;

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
    void priceAndStockMatchHubAndWrongSignIsRejected() throws Exception {
        mvc.perform(signed(post(OpenApiController.PRICE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"item_id":%d,"price_list":[{"model_id":0,"original_price":%d}]}
                                """.formatted(ITEM_ID, HUB_PRICE_SHOPEE)),
                OpenApiController.PRICE_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.warning").value(""))
                .andExpect(jsonPath("$.response.success_list[0].original_price").value(HUB_PRICE_SHOPEE));

        mvc.perform(signed(post(OpenApiController.STOCK_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"item_id":%d,"stock_list":[{"model_id":0,"seller_stock":[{"stock":%d}]}]}
                                """.formatted(ITEM_ID, HUB_STOCK)),
                OpenApiController.STOCK_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.success_list[0].stock").value(HUB_STOCK));

        mvc.perform(get("/api/simulator/shopee/items/" + ITEM_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.original_price").value(HUB_PRICE_SHOPEE))
                .andExpect(jsonPath("$.stock").value(HUB_STOCK));

        mvc.perform(signed(post(OpenApiController.PRICE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"item_id":%d,"price_list":[{"model_id":0,"original_price":1}]}
                                """.formatted(ITEM_ID)),
                OpenApiController.PRICE_PATH, "sai"))
                .andExpect(jsonPath("$.error").value("error_sign"));

        mvc.perform(get("/api/simulator/shopee/items/" + ITEM_ID))
                .andExpect(jsonPath("$.original_price").value(HUB_PRICE_SHOPEE));

        assertThat(store.jdbc().queryForObject(
                "SELECT original_price FROM tbl_shopee_price_list WHERE item_id = ? AND model_id = 0",
                Long.class, ITEM_ID)).isEqualTo(HUB_PRICE_SHOPEE);
        assertThat(store.jdbc().queryForObject(
                "SELECT stock FROM tbl_shopee_seller_stock WHERE item_id = ? AND model_id = 0 AND location_id = '-'",
                Long.class, ITEM_ID)).isEqualTo((long) HUB_STOCK);
    }

    @Test
    void orderDetailReturnsBuyerAndMaskedRecipientPhone() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"item_id":1,"item_sku":"LUMI-SUN-01","item_name":"Kem","quantity":1,"price":100000,
                                 "buyer_user_id":556677,"buyer_username":"lan.nguyen","recipient_name":"Lan",
                                 "recipient_phone":"0909 123 456"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        String orderSn = json.readTree(emitted.getResponse().getContentAsString()).get("order_sn").asString();

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH)
                        .param("order_sn_list", orderSn)
                        .param("response_optional_fields", "buyer_user_id,buyer_username,recipient_address"),
                OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.order_list[0].buyer_user_id").value(556677))
                .andExpect(jsonPath("$.response.order_list[0].buyer_username").value("lan.nguyen"))
                .andExpect(jsonPath("$.response.order_list[0].recipient_address.phone").value("*******456"));
        // Không xin thì không trả
        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH).param("order_sn_list", orderSn),
                        OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(jsonPath("$.response.order_list[0].recipient_address").doesNotExist())
                .andExpect(jsonPath("$.response.order_list[0].buyer_user_id").doesNotExist());
    }

    @Test
    void emittedOrderIsSignedAndDetailMatches() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"item_id":1,"item_sku":"LUMI-SUN-01","item_name":"Kem chống nắng kiềm dầu SPF50+ PA++++","quantity":2,"price":299000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body.code").value(3))
                .andExpect(jsonPath("$.body.data.status").value("READY_TO_SHIP"))
                .andExpect(jsonPath("$.body.data.completed_scenario").value(""))
                .andExpect(jsonPath("$.body.data.items").isArray())
                .andReturn();
        JsonNode body = json.readTree(emitted.getResponse().getContentAsString());
        String orderSn = body.get("order_sn").asString();
        String raw = body.get("raw_body").asString();
        String authorization = body.get("authorization").asString();
        assertThat(body.get("body").get("data").get("ordersn").asString()).isEqualTo(orderSn);
        assertThat(authorization).isEqualTo(ShopeeSign.push(shopee.pushCallbackUrl(), raw, shopee.partnerKey()));
        assertThat(body.get("body").has("data")).isTrue();
        assertThat(body.get("body").has("shop_id")).isTrue();
        assertThat(body.get("body").has("code")).isTrue();
        assertThat(body.get("body").has("timestamp")).isTrue();
        assertThat(body.get("body").get("data").has("ordersn")).isTrue();
        assertThat(body.get("body").get("data").has("status")).isTrue();
        assertThat(body.get("body").get("data").has("update_time")).isTrue();

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH)
                        .param("order_sn_list", orderSn)
                        .param("response_optional_fields", "item_list,total_amount"),
                OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.order_list[0].order_sn").value(orderSn))
                .andExpect(jsonPath("$.response.order_list[0].currency").value("VND"))
                .andExpect(jsonPath("$.response.order_list[0].total_amount").value(598000))
                .andExpect(jsonPath("$.response.order_list[0].item_list[0].item_sku").value("LUMI-SUN-01"))
                .andExpect(jsonPath("$.response.order_list[0].item_list[0].model_quantity_purchased").value(2));

        assertThat(store.jdbc().queryForObject(
                "SELECT currency FROM tbl_shopee_order WHERE order_sn = ?", String.class, orderSn)).isEqualTo("VND");
        assertThat(store.jdbc().queryForObject(
                "SELECT item_sku FROM tbl_shopee_order_item WHERE order_sn = ?", String.class, orderSn)).isEqualTo("LUMI-SUN-01");
        assertThat(store.jdbc().queryForObject(
                "SELECT ordersn FROM tbl_shopee_push WHERE order_sn = ?", String.class, orderSn)).isEqualTo(orderSn);
        assertThat(store.jdbc().queryForObject(
                "SELECT code FROM tbl_shopee_push WHERE order_sn = ?", Integer.class, orderSn)).isEqualTo(3);

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH)
                        .param("order_sn_list", orderSn),
                OpenApiController.ORDER_DETAIL_PATH, "sai"))
                .andExpect(jsonPath("$.error").value("error_sign"));
    }

    @Test
    void buyerWebchatCanBeReadAndAnswered() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/webchat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"from_id":165105353,"from_user_name":"nguyen.a","text":"Đơn của tôi đang ở đâu?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body.code").value(10))
                .andExpect(jsonPath("$.body.msg_id").value(""))
                .andExpect(jsonPath("$.body.data.type").value("message"))
                .andExpect(jsonPath("$.body.data.region").value("VN"))
                .andExpect(jsonPath("$.body.data.content.from_id").value(165105353))
                .andExpect(jsonPath("$.body.data.content.to_id").value((int) shopee.shopId()))
                .andExpect(jsonPath("$.body.data.content.message_type").value("text"))
                .andExpect(jsonPath("$.body.data.content.content.text").value("Đơn của tôi đang ở đâu?"))
                .andExpect(jsonPath("$.body.data.content.region").value("VN"))
                .andExpect(jsonPath("$.body.data.content.is_in_chatbot_session").value(false))
                .andExpect(jsonPath("$.body.data.content.quoted_msg.message_id").value(""))
                .andExpect(jsonPath("$.body.data.content.sub_account_id").value(0))
                .andExpect(jsonPath("$.body.data.content.sub_account_name").value(0))
                .andExpect(jsonPath("$.body.data.content.business_type").value(0))
                .andExpect(jsonPath("$.body.data.content.status").value("user_chat"))
                .andExpect(jsonPath("$.body.data.content.to_shop_id").value((int) shopee.shopId()))
                .andExpect(jsonPath("$.body.data.content.from_shop_id").value(0))
                .andExpect(jsonPath("$.body.shop_id").value((int) shopee.shopId()))
                .andReturn();
        JsonNode body = json.readTree(emitted.getResponse().getContentAsString());
        String raw = body.get("raw_body").asString();
        String conversationId = body.get("conversation_id").asString();
        assertThat(body.get("authorization").asString())
                .isEqualTo(ShopeeSign.push(shopee.pushCallbackUrl(), raw, shopee.partnerKey()));
        assertThat(store.jdbc().queryForObject(
                "SELECT code FROM tbl_shopee_webchat_push WHERE message_id = ?",
                Integer.class, Long.parseLong(body.get("message_id").asString()))).isEqualTo(10);

        mvc.perform(signed(get(OpenApiController.CONVERSATION_LIST_PATH),
                OpenApiController.CONVERSATION_LIST_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.response.conversations[0].conversation_id").value(conversationId))
                .andExpect(jsonPath("$.response.conversations[0].to_id").value(165105353))
                .andExpect(jsonPath("$.response.conversations[0].to_name").value("nguyen.a"))
                .andExpect(jsonPath("$.response.conversations[0].unread_count").value(1))
                .andExpect(jsonPath("$.response.conversations[0].latest_message_content.text").value("Đơn của tôi đang ở đâu?"));

        mvc.perform(signed(get(OpenApiController.GET_MESSAGE_PATH)
                        .param("conversation_id", conversationId),
                OpenApiController.GET_MESSAGE_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.messages[0].content.text").value("Đơn của tôi đang ở đâu?"))
                .andExpect(jsonPath("$.response.messages[0].status").value("user_chat"))
                .andExpect(jsonPath("$.response.page_result.next_offset").value(""));

        mvc.perform(signed(post(OpenApiController.SEND_MESSAGE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to_id":165105353,"message_type":"text","content":{"text":"Đơn đang được chuẩn bị"}}
                                """),
                OpenApiController.SEND_MESSAGE_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.response.conversation_id").value(conversationId))
                .andExpect(jsonPath("$.response.message_type").value("text"))
                .andExpect(jsonPath("$.response.content.text").value("Đơn đang được chuẩn bị"));

        mvc.perform(signed(get(OpenApiController.GET_MESSAGE_PATH)
                        .param("conversation_id", conversationId),
                OpenApiController.GET_MESSAGE_PATH))
                .andExpect(jsonPath("$.response.messages.length()").value(2))
                .andExpect(jsonPath("$.response.messages[1].from_id").value((int) shopee.shopId()))
                .andExpect(jsonPath("$.response.messages[1].status").value("normal"));

        mvc.perform(signed(get(OpenApiController.CONVERSATION_LIST_PATH),
                OpenApiController.CONVERSATION_LIST_PATH))
                .andExpect(jsonPath("$.response.conversations[0].unread_count").value(0));

        mvc.perform(signed(post(OpenApiController.SEND_MESSAGE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to_id":165105353,"message_type":"text","content":{"text":"không được lưu"}}
                                """),
                OpenApiController.SEND_MESSAGE_PATH, "sai"))
                .andExpect(jsonPath("$.error").value("error_sign"));
        assertThat(store.jdbc().queryForObject(
                "SELECT COUNT(*) FROM tbl_shopee_message WHERE conversation_id = ?",
                Integer.class, Long.parseLong(conversationId))).isEqualTo(2);

        mvc.perform(signed(post(OpenApiController.SEND_MESSAGE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to_id":165105353,"message_type":"order","content":{"order_sn":"KHONG-CO"}}
                                """),
                OpenApiController.SEND_MESSAGE_PATH))
                .andExpect(jsonPath("$.error").value("error_param"));
    }

    /** T-53.3: shop xác nhận giao = get_shipping_parameter rồi ship_order kiểu pickup; READY_TO_SHIP → PROCESSED. */
    @Test
    void webchatWaitsForShopReplyWhenAsked() throws Exception {
        // T-21.6: bench gửi tin kèm deliver + wait_ms, simulator chờ shop trả lời qua send_message.
        long buyerId = 7_770_001L;
        Thread shop = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return;
            }
            store.appendMessage(shopee.shopId(), buyerId, "", false, shopee.shopId(), "", buyerId, "bench",
                    "text", "{\"text\":\"Dạ còn hàng ạ\"}", "normal", Instant.now().getEpochSecond());
        });
        shop.start();
        mvc.perform(post("/api/simulator/shopee/webchat").contentType(MediaType.APPLICATION_JSON).content("""
                        {"from_id":%d,"from_user_name":"bench","text":"Còn hàng không?","deliver":true,"wait_ms":5000}
                        """.formatted(buyerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply.from_id").value(shopee.shopId()))
                .andExpect(jsonPath("$.reply.content.text").value("Dạ còn hàng ạ"))
                .andExpect(jsonPath("$.reply_latency_ms").isNumber());
        shop.join();

        // Không ai trả lời: chờ hết wait_ms rồi trả reply null.
        mvc.perform(post("/api/simulator/shopee/webchat").contentType(MediaType.APPLICATION_JSON).content("""
                        {"from_id":7770002,"from_user_name":"bench","text":"Alo","deliver":true,"wait_ms":300}
                        """))
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void shipOrderMovesReadyToShipToProcessedAndPushesStatus() throws Exception {
        String orderSn = emitOrder();
        MvcResult parameter = mvc.perform(signed(get(OpenApiController.SHIPPING_PARAMETER_PATH).param("order_sn", orderSn),
                        OpenApiController.SHIPPING_PARAMETER_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.response.info_needed.pickup[0]").value("address_id"))
                .andExpect(jsonPath("$.response.pickup.address_list[0].address_id").value(OpenApiController.PICKUP_ADDRESS_ID))
                .andExpect(jsonPath("$.response.pickup.address_list[0].time_slot_list.length()").value(OpenApiController.PICKUP_DAYS))
                .andReturn();
        String timeId = json.readTree(parameter.getResponse().getContentAsString())
                .at("/response/pickup/address_list/0/time_slot_list/0/pickup_time_id").asString();

        // Khung giờ sai, kiểu dropoff: sàn từ chối, đơn giữ nguyên
        mvc.perform(signed(post(OpenApiController.SHIP_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","pickup":{"address_id":%d,"pickup_time_id":"1"}}
                        """.formatted(orderSn, OpenApiController.PICKUP_ADDRESS_ID)), OpenApiController.SHIP_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("logistics.pickup_time_invalid"));
        mvc.perform(signed(post(OpenApiController.SHIP_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","dropoff":{}}
                        """.formatted(orderSn)), OpenApiController.SHIP_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("logistics.ship_order_type_not_supported"));
        assertThat(store.order(orderSn).orElseThrow().status()).isEqualTo("READY_TO_SHIP");

        mvc.perform(signed(post(OpenApiController.SHIP_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","pickup":{"address_id":%d,"pickup_time_id":"%s"}}
                        """.formatted(orderSn, OpenApiController.PICKUP_ADDRESS_ID, timeId)), OpenApiController.SHIP_ORDER_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""));

        assertThat(store.order(orderSn).orElseThrow().status()).isEqualTo("PROCESSED");
        assertThat(store.jdbc().queryForList("SELECT status FROM tbl_shopee_push WHERE order_sn = ? ORDER BY id",
                String.class, orderSn)).containsExactly("READY_TO_SHIP", "PROCESSED");
        // Giao rồi thì không xác nhận lại được
        mvc.perform(signed(get(OpenApiController.SHIPPING_PARAMETER_PATH).param("order_sn", orderSn),
                        OpenApiController.SHIPPING_PARAMETER_PATH))
                .andExpect(jsonPath("$.error").value("logistics.order_status_error"));
    }

    /** T-59.4: đơn có phí ship, voucher của shop, ngày giao; trang đơn trả đủ và link mở dialog trên /ui. */
    @Test
    void orderWithShippingAndVoucherShowsOnOrderPage() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/orders").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":1,"item_sku":"LUMI-SUN-01","item_name":"Kem","quantity":2,"price":299000,
                         "estimated_shipping_fee":30000,"voucher_code":"SHOP20K","voucher_from_seller":20000,
                         "delivery_days":4,"buyer_user_id":880001001,"buyer_username":"lan.nguyen"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_amount").value(608000))
                .andReturn();
        JsonNode body = json.readTree(emitted.getResponse().getContentAsString());
        String orderSn = body.get("order_sn").asString();
        assertThat(body.get("order_url").asString()).endsWith("/ui/index.html#order=" + orderSn);

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH).param("order_sn_list", orderSn)
                        .param("response_optional_fields", "total_amount,estimated_shipping_fee"),
                        OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(jsonPath("$.response.order_list[0].total_amount").value(608000))
                .andExpect(jsonPath("$.response.order_list[0].estimated_shipping_fee").value(30000));

        mvc.perform(get("/api/simulator/shopee/orders/" + orderSn))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items_amount").value(598000))
                .andExpect(jsonPath("$.voucher_code").value("SHOP20K"))
                .andExpect(jsonPath("$.voucher_from_seller").value(20000))
                .andExpect(jsonPath("$.estimated_shipping_fee").value(30000))
                .andExpect(jsonPath("$.estimated_delivery_date").isNumber())
                .andExpect(jsonPath("$.buyer_username").value("lan.nguyen"));
        mvc.perform(get("/api/simulator/shopee/orders/NOPE")).andExpect(status().isNotFound());
    }

    /** T-53.3: huỷ đơn có lý do; OUT_OF_STOCK cần item_list đúng sản phẩm của đơn; huỷ rồi thì không huỷ lại. */
    @Test
    void multiLineOrderKeepsEveryLineAndTotal() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/orders").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_list":[
                          {"item_id":1,"item_sku":"LUMI-SUN-01","item_name":"Kem","quantity":2,"price":299000},
                          {"item_id":2,"item_sku":"LUMI-SER-02","item_name":"Serum","quantity":1,"price":150000,
                           "model_name":"30ml","model_sku":"LUMI-SER-02-30"}]}
                        """))
                .andExpect(status().isOk())
                .andReturn();
        String orderSn = json.readTree(emitted.getResponse().getContentAsString()).get("order_sn").asString();

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH).param("order_sn_list", orderSn)
                        .param("response_optional_fields", "item_list,total_amount"), OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(jsonPath("$.response.order_list[0].total_amount").value(748000))
                .andExpect(jsonPath("$.response.order_list[0].item_list.length()").value(2))
                .andExpect(jsonPath("$.response.order_list[0].item_list[0].item_sku").value("LUMI-SUN-01"))
                .andExpect(jsonPath("$.response.order_list[0].item_list[0].model_quantity_purchased").value(2))
                .andExpect(jsonPath("$.response.order_list[0].item_list[1].item_id").value(2))
                .andExpect(jsonPath("$.response.order_list[0].item_list[1].model_sku").value("LUMI-SER-02-30"));
        assertThat(store.jdbc().queryForObject("SELECT total_amount FROM tbl_shopee_order WHERE order_sn = ?",
                Long.class, orderSn)).isEqualTo(748_000L);

        // Huỷ vì hết hàng nhận item ở dòng thứ 2.
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"OUT_OF_STOCK","item_list":[{"item_id":2,"model_id":0}]}
                        """.formatted(orderSn)), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(jsonPath("$.error").value(""));

        // Lặp item, danh sách rỗng, số lượng 0 → error_param.
        for (String bad : List.of(
                "{\"item_list\":[{\"item_id\":1,\"item_sku\":\"A\",\"item_name\":\"A\",\"quantity\":1,\"price\":1},"
                        + "{\"item_id\":1,\"item_sku\":\"A\",\"item_name\":\"A\",\"quantity\":1,\"price\":1}]}",
                "{\"item_list\":[]}",
                "{\"item_id\":1,\"item_sku\":\"A\",\"item_name\":\"A\",\"quantity\":0,\"price\":1}")) {
            mvc.perform(post("/api/simulator/shopee/orders").contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(jsonPath("$.error").value("error_param"));
        }
    }

    @Test
    void cancelOrderRecordsSellerReason() throws Exception {
        String orderSn = emitOrder();
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"BORED"}
                        """.formatted(orderSn)), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("error_param"));
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"OUT_OF_STOCK","item_list":[{"item_id":999,"model_id":0}]}
                        """.formatted(orderSn)), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("error_param"));

        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"OUT_OF_STOCK","item_list":[{"item_id":%d,"model_id":0}]}
                        """.formatted(orderSn, ITEM_ID)), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.response.update_time").isNumber());

        mvc.perform(signed(get(OpenApiController.ORDER_DETAIL_PATH).param("order_sn_list", orderSn)
                        .param("response_optional_fields", "cancel_by,cancel_reason"), OpenApiController.ORDER_DETAIL_PATH))
                .andExpect(jsonPath("$.response.order_list[0].order_status").value("CANCELLED"))
                .andExpect(jsonPath("$.response.order_list[0].cancel_by").value("seller"))
                .andExpect(jsonPath("$.response.order_list[0].cancel_reason").value("OUT_OF_STOCK"));
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"CUSTOMER_REQUEST"}
                        """.formatted(orderSn)), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("order.order_status_error"));
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"NOPE","cancel_reason":"CUSTOMER_REQUEST"}
                        """), OpenApiController.CANCEL_ORDER_PATH))
                .andExpect(jsonPath("$.error").value("error_not_found"));
    }

    @Test
    void fulfillmentApisCheckSign() throws Exception {
        String orderSn = emitOrder();
        mvc.perform(signed(post(OpenApiController.CANCEL_ORDER_PATH).contentType(MediaType.APPLICATION_JSON).content("""
                        {"order_sn":"%s","cancel_reason":"CUSTOMER_REQUEST"}
                        """.formatted(orderSn)), OpenApiController.CANCEL_ORDER_PATH, "bad-sign"))
                .andExpect(jsonPath("$.error").value("error_sign"));
        assertThat(store.order(orderSn).orElseThrow().status()).isEqualTo("READY_TO_SHIP");
    }

    /** T-55.1: tạo 3 đánh giá, đọc bằng get_comment 2 trang (mới nhất trước), đánh giá sản phẩm khác không lẫn vào. */
    @Test
    void commentsArePagedNewestFirst() throws Exception {
        String orderSn = emitOrder();
        for (int star = 3; star <= 5; star++) {
            mvc.perform(post("/api/simulator/shopee/comments").contentType(MediaType.APPLICATION_JSON).content("""
                            {"item_id":%d,"rating_star":%d,"comment":"Lần %d","buyer_username":"lan.ng"}
                            """.formatted(ITEM_ID, star, star)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.comment_id").isNumber());
        }
        mvc.perform(post("/api/simulator/shopee/comments").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":777,"rating_star":1,"comment":"Sản phẩm khác"}
                        """)).andExpect(status().isOk());

        MvcResult first = mvc.perform(signed(get(OpenApiController.GET_COMMENT_PATH).param("item_id", Long.toString(ITEM_ID))
                        .param("cursor", "").param("page_size", "2"), OpenApiController.GET_COMMENT_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value(""))
                .andExpect(jsonPath("$.response.more").value(true))
                .andExpect(jsonPath("$.response.item_comment_list.length()").value(2))
                .andExpect(jsonPath("$.response.item_comment_list[0].rating_star").value(5))
                .andExpect(jsonPath("$.response.item_comment_list[0].comment").value("Lần 5"))
                .andExpect(jsonPath("$.response.item_comment_list[0].buyer_username").value("lan.ng"))
                .andExpect(jsonPath("$.response.item_comment_list[0].item_id").value(ITEM_ID))
                .andExpect(jsonPath("$.response.item_comment_list[0].create_time").isNumber())
                .andExpect(jsonPath("$.response.item_comment_list[1].rating_star").value(4))
                .andReturn();
        String cursor = json.readTree(first.getResponse().getContentAsString()).at("/response/next_cursor").asString();

        mvc.perform(signed(get(OpenApiController.GET_COMMENT_PATH).param("item_id", Long.toString(ITEM_ID))
                        .param("cursor", cursor).param("page_size", "2"), OpenApiController.GET_COMMENT_PATH))
                .andExpect(jsonPath("$.response.more").value(false))
                .andExpect(jsonPath("$.response.next_cursor").value(""))
                .andExpect(jsonPath("$.response.item_comment_list.length()").value(1))
                .andExpect(jsonPath("$.response.item_comment_list[0].rating_star").value(3));

        // Có mã đơn: lấy tên người mua của đơn; đơn không chứa sản phẩm hoặc không có thật thì từ chối
        mvc.perform(post("/api/simulator/shopee/comments").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":%d,"rating_star":5,"order_sn":"%s"}
                        """.formatted(ITEM_ID, orderSn)))
                .andExpect(jsonPath("$.order_sn").value(orderSn));
        mvc.perform(post("/api/simulator/shopee/comments").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":777,"rating_star":5,"order_sn":"%s"}
                        """.formatted(orderSn)))
                .andExpect(jsonPath("$.error").value("error_param"));
        mvc.perform(post("/api/simulator/shopee/comments").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":%d,"rating_star":6}
                        """.formatted(ITEM_ID)))
                .andExpect(jsonPath("$.error").value("error_param"));
        mvc.perform(get("/sim/ui/comments")).andExpect(jsonPath("$.length()").value(5));
    }

    @Test
    void getCommentChecksSignAndPageSize() throws Exception {
        mvc.perform(signed(get(OpenApiController.GET_COMMENT_PATH).param("item_id", "1"), OpenApiController.GET_COMMENT_PATH,
                        "bad-sign"))
                .andExpect(jsonPath("$.error").value("error_sign"));
        mvc.perform(signed(get(OpenApiController.GET_COMMENT_PATH).param("item_id", "1").param("page_size", "101"),
                        OpenApiController.GET_COMMENT_PATH))
                .andExpect(jsonPath("$.error").value("error_param"));
        mvc.perform(signed(get(OpenApiController.GET_COMMENT_PATH).param("item_id", "1"), OpenApiController.GET_COMMENT_PATH))
                .andExpect(jsonPath("$.response.more").value(false))
                .andExpect(jsonPath("$.response.item_comment_list.length()").value(0));
    }

    private String emitOrder() throws Exception {
        MvcResult emitted = mvc.perform(post("/api/simulator/shopee/orders").contentType(MediaType.APPLICATION_JSON).content("""
                        {"item_id":%d,"item_sku":"LUMI-SUN-01","item_name":"Kem","quantity":1,"price":299000}
                        """.formatted(ITEM_ID)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(emitted.getResponse().getContentAsString()).get("order_sn").asString();
    }

    private MockHttpServletRequestBuilder signed(MockHttpServletRequestBuilder request, String path) {
        return signed(request, path, null);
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
