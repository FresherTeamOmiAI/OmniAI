package com.omniai.channel.shopee;

import com.omniai.sync.PromotionChannelConnector.Pushed;
import com.omniai.sync.PromotionSnapshot;
import com.omniai.sync.SyncException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Khuyến mãi hub → Shopee (T-52.2): voucher qua {@code v2.voucher.*}, flash sale qua {@code v2.discount.*}. */
class ShopeePromotionConnectorTest {

    private static final long NOW = 1_800_000_000L;
    private static final String BASE = "http://shopee-sim.test";

    private MockRestServiceServer server;
    private ShopeePromotionConnector connector;

    @BeforeEach
    void setUp() {
        ShopeeChannelProperties props = new ShopeeChannelProperties();
        props.setApiBaseUrl(BASE);
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
        connector = new ShopeePromotionConnector(new ShopeeApiClient(props, builder.build(), JsonMapper.builder().build(),
                clock), clock);
    }

    private static String ok(String response) {
        return "{\"error\":\"\",\"message\":\"\",\"request_id\":\"r\",\"response\":" + response + "}";
    }

    private void expect(String path, String requestJson, String response) {
        var call = server.expect(requestTo(startsWith(BASE + path + "?")));
        if (requestJson != null) {
            call.andExpect(method(HttpMethod.POST)).andExpect(content().json(requestJson, JsonCompareMode.STRICT));
        }
        call.andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    private static PromotionSnapshot voucher(long startOffset) {
        return new PromotionSnapshot(7L, "SHOPEE", "VOUCHER", "Giảm 20k cuối tuần", "OMNI20K", 20_000L, 200_000L,
                Instant.ofEpochSecond(NOW + startOffset), Instant.ofEpochSecond(NOW + 86_400), true, List.of());
    }

    private static PromotionSnapshot flash(List<PromotionSnapshot.Item> items) {
        return new PromotionSnapshot(9L, "SHOPEE", "FLASH_SALE", "Flash 12.12", null, null, null,
                Instant.ofEpochSecond(NOW - 600), Instant.ofEpochSecond(NOW + 7_200), true, items);
    }

    @Test
    void newVoucherIsAddedWithLeadTimeWhenAlreadyStarted() {
        expect(ShopeePromotionConnector.ADD_VOUCHER, """
                {"voucher_name":"Giảm 20k cuối tuần #7","discount_amount":20000,"min_basket_price":200000,
                 "usage_quantity":1000,"end_time":%d,"voucher_code":"OMNI20K","start_time":%d,"voucher_type":1,
                 "reward_type":1}
                """.formatted(NOW + 86_400, NOW + 10), ok("{\"voucher_id\":70000001}"));

        Pushed pushed = connector.push(voucher(-60), null, Set.of());

        assertThat(pushed.externalId()).isEqualTo("voucher:70000001");
        server.verify();
    }

    @Test
    void ongoingVoucherKeepsStartAndCodeExpiredOneIsRecreated() {
        expect(ShopeePromotionConnector.GET_VOUCHER, null, ok("{\"voucher_id\":70000001,\"status\":\"ongoing\"}"));
        expect(ShopeePromotionConnector.UPDATE_VOUCHER, """
                {"voucher_id":70000001,"voucher_name":"Giảm 20k cuối tuần #7","discount_amount":20000,
                 "min_basket_price":200000,"usage_quantity":1000,"end_time":%d}
                """.formatted(NOW + 86_400), ok("{\"voucher_id\":70000001}"));
        expect(ShopeePromotionConnector.GET_VOUCHER, null, ok("{\"voucher_id\":70000001,\"status\":\"expired\"}"));
        server.expect(requestTo(startsWith(BASE + ShopeePromotionConnector.ADD_VOUCHER)))
                .andExpect(jsonPath("$.start_time").value(NOW + 3_600))
                .andRespond(withSuccess(ok("{\"voucher_id\":70000002}"), MediaType.APPLICATION_JSON));

        assertThat(connector.push(voucher(-60), "voucher:70000001", Set.of()).externalId()).isEqualTo("voucher:70000001");
        assertThat(connector.push(voucher(3_600), "voucher:70000001", Set.of()).externalId()).isEqualTo("voucher:70000002");
        server.verify();
    }

    @Test
    void newDiscountAddsOnlyItemsAlreadyOnShopee() {
        expect(ShopeePromotionConnector.ADD_DISCOUNT, """
                {"discount_name":"Flash 12.12 #9","start_time":%d,"end_time":%d}
                """.formatted(NOW + 10, NOW + 7_200), ok("{\"discount_id\":60000001}"));
        expect(ShopeePromotionConnector.ADD_DISCOUNT_ITEM, """
                {"discount_id":60000001,"item_list":[{"item_id":880000001,"item_promotion_price":199000,"purchase_limit":0}]}
                """, ok("{\"discount_id\":60000001,\"count\":1,\"error_list\":[]}"));

        Pushed pushed = connector.push(flash(List.of(new PromotionSnapshot.Item(1L, "A", 199_000, "880000001"),
                new PromotionSnapshot.Item(2L, "B", 99_000, null))), null, Set.of());

        assertThat(pushed.externalId()).isEqualTo("discount:60000001");
        assertThat(pushed.skus()).containsExactly("880000001");
        server.verify();
    }

    @Test
    void existingDiscountIsReconciledWithShopeeItems() {
        expect(ShopeePromotionConnector.GET_DISCOUNT, null, ok("""
                {"discount_id":60000001,"status":"upcoming","item_list":[{"item_id":880000001},{"item_id":880000003}]}
                """));
        expect(ShopeePromotionConnector.UPDATE_DISCOUNT, """
                {"discount_id":60000001,"discount_name":"Flash 12.12 #9","start_time":%d,"end_time":%d}
                """.formatted(NOW + 10, NOW + 7_200), ok("{\"discount_id\":60000001}"));
        expect(ShopeePromotionConnector.ADD_DISCOUNT_ITEM, """
                {"discount_id":60000001,"item_list":[{"item_id":880000002,"item_promotion_price":89000,"purchase_limit":0}]}
                """, ok("{\"error_list\":[]}"));
        expect(ShopeePromotionConnector.UPDATE_DISCOUNT_ITEM, """
                {"discount_id":60000001,"item_list":[{"item_id":880000001,"item_promotion_price":179000,"purchase_limit":0}]}
                """, ok("{\"error_list\":[]}"));
        expect(ShopeePromotionConnector.DELETE_DISCOUNT_ITEM, "{\"discount_id\":60000001,\"item_id\":880000003}",
                ok("{\"error_list\":[]}"));

        Pushed pushed = connector.push(flash(List.of(new PromotionSnapshot.Item(1L, "A", 179_000, "880000001"),
                new PromotionSnapshot.Item(2L, "B", 89_000, "880000002"))), "discount:60000001", Set.of("880000001"));

        assertThat(pushed.skus()).containsExactly("880000001", "880000002");
        server.verify();
    }

    @Test
    void itemErrorsAndMissingListingsAreNotRetried() {
        assertThatThrownBy(() -> connector.push(flash(List.of(new PromotionSnapshot.Item(1L, "A", 1, null))), null, Set.of()))
                .isInstanceOf(SyncException.class).hasMessageContaining("Chưa có SKU")
                .satisfies(e -> assertThat(((SyncException) e).retryable()).isFalse());

        expect(ShopeePromotionConnector.ADD_DISCOUNT, null, ok("{\"discount_id\":60000001}"));
        expect(ShopeePromotionConnector.ADD_DISCOUNT_ITEM, null,
                ok("{\"error_list\":[{\"item_id\":880000001,\"fail_message\":\"item_promotion_price phải nhỏ hơn giá gốc.\"}]}"));
        server.expect(requestTo(startsWith(BASE + ShopeePromotionConnector.ADD_VOUCHER)))
                .andRespond(withSuccess("{\"error\":\"voucher.error_code_duplicate\",\"message\":\"x\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> connector.push(flash(List.of(new PromotionSnapshot.Item(1L, "A", 999_000, "880000001"))),
                null, Set.of()))
                .isInstanceOf(SyncException.class).hasMessageContaining("nhỏ hơn giá gốc")
                .satisfies(e -> assertThat(((SyncException) e).retryable()).isFalse());

        assertThatThrownBy(() -> connector.push(voucher(60), null, Set.of()))
                .isInstanceOf(SyncException.class)
                .satisfies(e -> assertThat(((SyncException) e).retryable()).isFalse());
        assertThatThrownBy(() -> connector.push(voucher(60), "abc", Set.of())).isInstanceOf(SyncException.class);
        server.verify();
    }

    @Test
    void deactivateDeletesUpcomingEndsOngoingAndIgnoresGone() {
        expect(ShopeePromotionConnector.GET_VOUCHER, null, ok("{\"status\":\"upcoming\"}"));
        expect(ShopeePromotionConnector.DELETE_VOUCHER, "{\"voucher_id\":70000001}", ok("{\"voucher_id\":70000001}"));
        server.expect(requestTo(startsWith(BASE + ShopeePromotionConnector.GET_DISCOUNT)))
                .andExpect(queryParam("discount_id", "60000001"))
                .andRespond(withSuccess(ok("{\"status\":\"ongoing\"}"), MediaType.APPLICATION_JSON));
        expect(ShopeePromotionConnector.END_DISCOUNT, "{\"discount_id\":60000001}", ok("{\"discount_id\":60000001}"));
        server.expect(requestTo(startsWith(BASE + ShopeePromotionConnector.GET_DISCOUNT)))
                .andRespond(withSuccess("{\"error\":\"discount.error_not_found\",\"message\":\"x\"}", MediaType.APPLICATION_JSON));

        connector.deactivate("voucher:70000001");
        connector.deactivate("discount:60000001");
        connector.deactivate("discount:60000002");
        connector.deactivate(null);
        server.verify();
    }
}
