package com.omniai.channel.shopee;

import com.omniai.channel.shopee.ShopeeApiClient.ShopeeApiException;
import com.omniai.order.OrderStatusPushFailed;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** US-53 (T-53.3): xác nhận = get_shipping_parameter + ship_order (pickup); huỷ = cancel_order. */
class ShopeeOrderStatusPusherTest {

    private static final String SN = "2612ABCDEF0001";
    private final JsonMapper json = JsonMapper.builder().build();
    private final ShopeeApiClient api = mock(ShopeeApiClient.class);
    private final ShopeeOrderStatusPusher pusher = new ShopeeOrderStatusPusher(api);

    @Test
    void confirmShipsWithDefaultPickupAddressAndEarliestSlot() {
        when(api.get(ShopeeOrderStatusPusher.SHIPPING_PARAMETER_PATH, Map.of("order_sn", SN))).thenReturn(json.readTree("""
                {"info_needed": {"pickup": ["address_id", "pickup_time_id"], "dropoff": []},
                 "pickup": {"address_list": [
                   {"address_id": 11, "address_flag": ["pickup_address"],
                    "time_slot_list": [{"pickup_time_id": "x"}]},
                   {"address_id": 22, "address_flag": ["default_address", "pickup_address"],
                    "time_slot_list": [{"pickup_time_id": "1764806400"}, {"pickup_time_id": "1764892800"}]}
                 ]}}"""));

        assertThat(pusher.confirm(SN)).isEqualTo("PROCESSED");

        verify(api).post(ShopeeOrderStatusPusher.SHIP_ORDER_PATH, Map.of("order_sn", SN,
                "pickup", Map.of("address_id", 22L, "pickup_time_id", "1764806400")));
    }

    @Test
    void confirmFailsWhenNoPickupSlotAndDoesNotShip() {
        when(api.get(eq(ShopeeOrderStatusPusher.SHIPPING_PARAMETER_PATH), any())).thenReturn(json.readTree("""
                {"info_needed": {"pickup": ["address_id", "pickup_time_id"]},
                 "pickup": {"address_list": [{"address_id": 22, "address_flag": ["pickup_address"],
                                              "time_slot_list": []}]}}"""));

        assertThatThrownBy(() -> pusher.confirm(SN)).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("khung giờ");
        verify(api, never()).post(eq(ShopeeOrderStatusPusher.SHIP_ORDER_PATH), any());
    }

    @Test
    void shopeeRejectionBecomesOrderStatusPushFailed() {
        when(api.get(eq(ShopeeOrderStatusPusher.SHIPPING_PARAMETER_PATH), any())).thenThrow(new ShopeeApiException(
                "logistics.order_status_error", "Order status PROCESSED is not READY_TO_SHIP.", false));

        assertThatThrownBy(() -> pusher.confirm(SN)).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("Shopee từ chối xác nhận đơn " + SN)
                .hasMessageContaining("READY_TO_SHIP");
    }

    @Test
    void cancelSendsReasonAsIs() {
        pusher.cancel(SN, "CUSTOMER_REQUEST");

        verify(api).post(ShopeeOrderStatusPusher.CANCEL_ORDER_PATH, Map.of("order_sn", SN,
                "cancel_reason", "CUSTOMER_REQUEST"));
        verify(api, never()).get(eq(ShopeeOrderConnector.ORDER_DETAIL_PATH), any());
    }

    @Test
    void cancelOutOfStockSendsItemListFromOrderDetail() {
        when(api.get(ShopeeOrderConnector.ORDER_DETAIL_PATH, Map.of("order_sn_list", SN,
                "response_optional_fields", "item_list"))).thenReturn(json.readTree("""
                {"order_list": [{"order_sn": "%s", "item_list": [{"item_id": 800000123, "model_id": 0}]}]}
                """.formatted(SN)));

        pusher.cancel(SN, "OUT_OF_STOCK");

        verify(api).post(ShopeeOrderStatusPusher.CANCEL_ORDER_PATH, Map.of("order_sn", SN,
                "cancel_reason", "OUT_OF_STOCK", "item_list", List.of(Map.of("item_id", 800000123L, "model_id", 0L))));
    }

    @Test
    void networkErrorOnCancelBecomesOrderStatusPushFailed() {
        when(api.post(eq(ShopeeOrderStatusPusher.CANCEL_ORDER_PATH), any()))
                .thenThrow(new ShopeeApiException("io", "Không gọi được Shopee", true));

        assertThatThrownBy(() -> pusher.cancel(SN, "UNDELIVERABLE_AREA")).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("huỷ đơn " + SN);
    }
}
