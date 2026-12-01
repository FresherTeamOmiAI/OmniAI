package com.omniai.channel.shopee;

import com.omniai.common.ChannelType;
import com.omniai.identity.LinkErrors.OrderLookupUnavailable;
import com.omniai.identity.OrderOwnerLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Optional;

/**
 * Người mua + SĐT nhận hàng của đơn Shopee cho liên kết bằng mã đơn (US-26): {@code v2.order.get_order_detail} với
 * optional field {@code buyer_user_id,recipient_address}. Shopee báo {@code error_param} khi không có đơn.
 */
@Component
public class ShopeeOrderOwnerLookup implements OrderOwnerLookup {

    private static final Logger log = LoggerFactory.getLogger(ShopeeOrderOwnerLookup.class);
    static final String OPTIONAL_FIELDS = "buyer_user_id,recipient_address";

    private final ShopeeApiClient api;

    public ShopeeOrderOwnerLookup(ShopeeApiClient api) {
        this.api = api;
    }

    @Override
    public ChannelType channel() {
        return ChannelType.SHOPEE;
    }

    @Override
    public Optional<OrderOwner> find(String orderId) {
        JsonNode list;
        try {
            list = api.get(ShopeeOrderConnector.ORDER_DETAIL_PATH, Map.of("order_sn_list", orderId,
                    "response_optional_fields", OPTIONAL_FIELDS)).path("order_list");
        } catch (ShopeeApiClient.ShopeeApiException e) {
            if ("error_param".equals(e.error())) {
                return Optional.empty(); // không có đơn
            }
            log.warn("Shopee get_order_detail lỗi khi tra mã đơn: {}", e.getMessage());
            throw new OrderLookupUnavailable("Chưa tra được đơn trên Shopee, bạn thử lại sau nhé");
        } catch (RuntimeException e) {
            log.warn("Không gọi được Shopee get_order_detail: {}", e.toString());
            throw new OrderLookupUnavailable("Chưa tra được đơn trên Shopee, bạn thử lại sau nhé");
        }
        if (!list.isArray() || list.isEmpty()) {
            return Optional.empty();
        }
        JsonNode order = list.get(0);
        String buyer = order.path("buyer_user_id").asString("");
        String phone = order.path("recipient_address").path("phone").asString("");
        return Optional.of(new OrderOwner(buyer.isBlank() || "0".equals(buyer) ? null : buyer,
                phone.isBlank() ? null : phone));
    }
}
