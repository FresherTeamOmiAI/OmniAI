package com.omniai.channel.tiktok;

import com.omniai.order.OrderStatusPushFailed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Đẩy xác nhận / huỷ đơn TikTok ra sàn (T-53.2): Ship Package theo package của đơn, Cancel Order với lý do seller. */
class TiktokOrderStatusPusherTest {

    private TiktokShopClient client;
    private TiktokTokenManager tokens;
    private TiktokOrderStatusPusher pusher;

    @BeforeEach
    void setUp() {
        client = mock(TiktokShopClient.class);
        tokens = mock(TiktokTokenManager.class);
        when(tokens.activeShopId()).thenReturn(Optional.of("shop-1"));
        pusher = new TiktokOrderStatusPusher(client, tokens);
    }

    private static TiktokModels.Order order(String id, List<TiktokModels.OrderPackage> packages) {
        return new TiktokModels.Order(id, "AWAITING_SHIPMENT", "buyer", 1, 2, null, List.of(), null, packages);
    }

    @Test
    void confirmShipsThePackageOfTheOrder() {
        when(client.getOrders("shop-1", List.of("o-1"))).thenReturn(List.of(order("o-1",
                List.of(new TiktokModels.OrderPackage("pkg-9")))));

        assertThat(pusher.confirm("o-1")).isEqualTo("AWAITING_COLLECTION");
        verify(client).shipPackage("shop-1", "pkg-9");
    }

    @Test
    void confirmFailsWhenOrderOrPackageIsMissing() {
        when(client.getOrders("shop-1", List.of("o-2"))).thenReturn(List.of());
        assertThatThrownBy(() -> pusher.confirm("o-2")).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("không thấy đơn");

        when(client.getOrders("shop-1", List.of("o-3"))).thenReturn(List.of(order("o-3", List.of())));
        assertThatThrownBy(() -> pusher.confirm("o-3")).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("chưa có package");
        verify(client, never()).shipPackage(anyString(), anyString());
    }

    @Test
    void cancelMapsHubReasonToTiktokSellerReason() {
        pusher.cancel("o-4", "OUT_OF_STOCK");
        verify(client).cancelOrder("shop-1", "o-4", "seller_cancel_out_of_stock");

        pusher.cancel("o-5", "CUSTOMER_REQUEST");
        verify(client).cancelOrder("shop-1", "o-5", "seller_cancel_buyer_request");

        assertThatThrownBy(() -> pusher.cancel("o-6", "BOGUS")).isInstanceOf(OrderStatusPushFailed.class);
    }

    @Test
    void tiktokErrorsAndMissingAuthorizationBecomePushFailed() {
        when(client.getOrders("shop-1", List.of("o-7"))).thenReturn(List.of(order("o-7",
                List.of(new TiktokModels.OrderPackage("pkg-7")))));
        doThrow(new TiktokApiException(11006013, "Failed to ship package.", "req", 200))
                .when(client).shipPackage("shop-1", "pkg-7");
        assertThatThrownBy(() -> pusher.confirm("o-7")).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("Failed to ship package");

        when(tokens.activeShopId()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> pusher.cancel("o-8", "OUT_OF_STOCK")).isInstanceOf(OrderStatusPushFailed.class)
                .hasMessageContaining("ủy quyền");
    }
}
