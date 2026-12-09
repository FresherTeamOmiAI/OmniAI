package com.omniai.channel.shopee;

import com.omniai.order.MarketplaceOrder;
import com.omniai.order.MarketplaceOrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Đơn Shopee về hub (T-51.3, US-51). Push code 3 (order status) chỉ có {@code ordersn} và trạng thái, nên hub gọi
 * {@code v2.order.get_order_detail} lấy đơn đầy đủ rồi lưu qua {@link MarketplaceOrderService}. Chữ ký push và chống
 * trùng đã ở {@link ShopeePushController}; chống trùng đơn nằm ở DB (kênh, mã đơn). Owner: TuTM.
 */
@Component
public class ShopeeOrderConnector {

    private static final Logger log = LoggerFactory.getLogger(ShopeeOrderConnector.class);
    static final String CHANNEL = "SHOPEE";
    static final int ORDER_STATUS_PUSH = 3;
    static final String ORDER_DETAIL_PATH = "/api/v2/order/get_order_detail";
    static final String OPTIONAL_FIELDS = "buyer_user_id,item_list,total_amount,recipient_address";

    private final ShopeeApiClient api;
    private final MarketplaceOrderService orders;

    public ShopeeOrderConnector(ShopeeApiClient api, MarketplaceOrderService orders) {
        this.api = api;
        this.orders = orders;
    }

    public static boolean isOrderPush(JsonNode push) {
        return push != null && push.path("code").asInt() == ORDER_STATUS_PUSH;
    }

    public Optional<MarketplaceOrderService.Saved> onOrderPush(JsonNode push) {
        String orderSn = push.path("data").path("ordersn").asString("");
        if (orderSn.isBlank()) {
            log.warn("Shopee: push code 3 thiếu ordersn");
            return Optional.empty();
        }
        JsonNode list = api.get(ORDER_DETAIL_PATH, Map.of("order_sn_list", orderSn,
                "response_optional_fields", OPTIONAL_FIELDS)).path("order_list");
        if (!list.isArray() || list.isEmpty()) {
            log.warn("Shopee: get_order_detail không thấy đơn {}", orderSn);
            return Optional.empty();
        }
        MarketplaceOrder order = toMarketplace(list.get(0));
        try {
            return Optional.of(orders.save(order));
        } catch (DataIntegrityViolationException e) {
            log.info("Shopee: đơn {} vừa được lưu ở luồng khác, ghi lại", orderSn);
            return Optional.of(orders.save(order));
        }
    }

    /** SKU hub: {@code model_sku} nếu có (biến thể), không thì {@code item_sku}. */
    static MarketplaceOrder toMarketplace(JsonNode o) {
        List<MarketplaceOrder.Line> lines = new ArrayList<>();
        for (JsonNode item : o.path("item_list")) {
            String sku = item.path("model_sku").asString("");
            if (sku.isBlank()) {
                sku = item.path("item_sku").asString("");
            }
            if (sku.isBlank()) {
                sku = "SP-" + item.path("item_id").asString("");
            }
            long price = item.path("model_discounted_price").asLong(item.path("model_original_price").asLong(0));
            lines.add(new MarketplaceOrder.Line(sku, item.path("item_name").asString(sku), price,
                    Math.max(1, item.path("model_quantity_purchased").asInt(1))));
        }
        long total = o.has("total_amount") ? o.path("total_amount").asLong()
                : lines.stream().mapToLong(l -> l.unitPrice() * l.quantity()).sum();
        String buyer = o.path("buyer_user_id").asString("");
        long created = o.path("create_time").asLong(0);
        long updated = o.path("update_time").asLong(0);
        return new MarketplaceOrder(CHANNEL, o.path("order_sn").asString(), buyer.isBlank() || "0".equals(buyer) ? null : buyer,
                o.path("order_status").asString(), total,
                created > 0 ? Instant.ofEpochSecond(created) : null,
                updated > 0 ? Instant.ofEpochSecond(updated) : null, lines, recipient(o.path("recipient_address")));
    }

    /**
     * Người nhận (T-37.3) từ {@code recipient_address}. Shopee VN: {@code state} = tỉnh, {@code city} = quận / huyện
     * (theo tài liệu v2 get_order_detail, CHƯA ĐỐI CHIẾU với đơn thật); thiếu thì tách từ {@code full_address}.
     */
    static MarketplaceOrder.Recipient recipient(JsonNode a) {
        if (a == null || !a.isObject()) {
            return null;
        }
        return MarketplaceOrder.Recipient.of(a.path("name").asString(null), a.path("phone").asString(null),
                a.path("state").asString(null), a.path("city").asString(null), a.path("full_address").asString(null));
    }
}
