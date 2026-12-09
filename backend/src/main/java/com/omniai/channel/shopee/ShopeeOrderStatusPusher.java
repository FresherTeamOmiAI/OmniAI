package com.omniai.channel.shopee;

import com.omniai.channel.shopee.ShopeeApiClient.ShopeeApiException;
import com.omniai.order.OrderStatusPushFailed;
import com.omniai.order.OrderStatusPusher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Đẩy quyết định của admin về đơn Shopee ra sàn (T-53.3, US-53), cài {@link OrderStatusPusher} (T-53.1).
 * <ul>
 *   <li>Xác nhận = {@code v2.logistics.get_shipping_parameter} lấy địa chỉ lấy hàng mặc định + khung giờ sớm nhất,
 *       rồi {@code v2.logistics.ship_order} kiểu pickup. Trạng thái mới theo sàn: {@code PROCESSED}.</li>
 *   <li>Huỷ = {@code v2.order.cancel_order}; mã lý do của hub trùng mã Shopee. {@code OUT_OF_STOCK} cần
 *       {@code item_list} nên hub lấy từ {@code get_order_detail}.</li>
 * </ul>
 * Path, body theo tài liệu Open Platform v2, chưa đối chiếu shop thật (docs/channel-api/shopee.md mục 7). Lỗi của
 * sàn / mạng bọc thành {@link OrderStatusPushFailed}: admin thấy 502, hub không đổi gì. Owner: LucVT (nhận từ ChienPX).
 */
@Component
public class ShopeeOrderStatusPusher implements OrderStatusPusher {

    static final String CHANNEL = "SHOPEE";
    static final String AFTER_SHIP = "PROCESSED";
    static final String SHIPPING_PARAMETER_PATH = "/api/v2/logistics/get_shipping_parameter";
    static final String SHIP_ORDER_PATH = "/api/v2/logistics/ship_order";
    static final String CANCEL_ORDER_PATH = "/api/v2/order/cancel_order";

    private final ShopeeApiClient api;

    public ShopeeOrderStatusPusher(ShopeeApiClient api) {
        this.api = api;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public String confirm(String externalOrderId) {
        return call("xác nhận", externalOrderId, () -> {
            JsonNode parameter = api.get(SHIPPING_PARAMETER_PATH, Map.of("order_sn", externalOrderId));
            if (!parameter.path("info_needed").path("pickup").isArray()) {
                throw new OrderStatusPushFailed("Đơn Shopee " + externalOrderId + " không giao được kiểu lấy hàng tận nơi",
                        null);
            }
            JsonNode address = pickupAddress(parameter.path("pickup").path("address_list"));
            if (address == null) {
                throw new OrderStatusPushFailed("Shop Shopee chưa có địa chỉ lấy hàng", null);
            }
            JsonNode slots = address.path("time_slot_list");
            if (!slots.isArray() || slots.isEmpty()) {
                throw new OrderStatusPushFailed("Shopee không còn khung giờ lấy hàng cho đơn " + externalOrderId, null);
            }
            Map<String, Object> pickup = new LinkedHashMap<>();
            pickup.put("address_id", address.path("address_id").asLong());
            pickup.put("pickup_time_id", slots.get(0).path("pickup_time_id").asString());
            api.post(SHIP_ORDER_PATH, Map.of("order_sn", externalOrderId, "pickup", pickup));
            return AFTER_SHIP;
        });
    }

    @Override
    public void cancel(String externalOrderId, String reason) {
        call("huỷ", externalOrderId, () -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("order_sn", externalOrderId);
            body.put("cancel_reason", reason);
            if ("OUT_OF_STOCK".equals(reason)) {
                body.put("item_list", items(externalOrderId));
            }
            return api.post(CANCEL_ORDER_PATH, body);
        });
    }

    /** Địa chỉ có cờ {@code pickup_address}, ưu tiên cái {@code default_address}; không có cờ thì lấy cái đầu. */
    private static JsonNode pickupAddress(JsonNode addresses) {
        if (!addresses.isArray() || addresses.isEmpty()) {
            return null;
        }
        JsonNode pickup = null;
        for (JsonNode a : addresses) {
            List<String> flags = a.path("address_flag").valueStream().map(f -> f.asString("")).toList();
            if (flags.contains("pickup_address") && flags.contains("default_address")) {
                return a;
            }
            if (pickup == null && flags.contains("pickup_address")) {
                pickup = a;
            }
        }
        return pickup != null ? pickup : addresses.get(0);
    }

    /** {@code item_list[{item_id, model_id}]} của đơn, cho huỷ vì hết hàng. */
    private List<Map<String, Object>> items(String orderSn) {
        JsonNode list = api.get(ShopeeOrderConnector.ORDER_DETAIL_PATH,
                Map.of("order_sn_list", orderSn, "response_optional_fields", "item_list")).path("order_list");
        if (!list.isArray() || list.isEmpty()) {
            throw new OrderStatusPushFailed("Shopee không thấy đơn " + orderSn, null);
        }
        List<Map<String, Object>> items = list.get(0).path("item_list").valueStream()
                .map(i -> Map.<String, Object>of("item_id", i.path("item_id").asLong(), "model_id", i.path("model_id").asLong()))
                .toList();
        if (items.isEmpty()) {
            throw new OrderStatusPushFailed("Đơn Shopee " + orderSn + " không có sản phẩm", null);
        }
        return items;
    }

    private interface Call<T> {
        T run();
    }

    private static <T> T call(String action, String orderId, Call<T> body) {
        try {
            return body.run();
        } catch (OrderStatusPushFailed e) {
            throw e;
        } catch (ShopeeApiException e) {
            throw new OrderStatusPushFailed("Shopee từ chối " + action + " đơn " + orderId + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new OrderStatusPushFailed("Không gọi được Shopee để " + action + " đơn " + orderId + ": " + e, e);
        }
    }
}
