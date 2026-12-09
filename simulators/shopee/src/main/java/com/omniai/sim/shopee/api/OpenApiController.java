package com.omniai.sim.shopee.api;

import com.omniai.sim.shopee.SimProperties;
import com.omniai.sim.shopee.common.ShopeeSign;
import com.omniai.sim.shopee.push.PushDispatcher;
import com.omniai.sim.shopee.review.ItemReviewer;
import com.omniai.sim.shopee.store.ShopeeStore;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Simulator Shopee theo schema Open Platform v2. Owner: ChienPX. T-50.3, T-51.1, T-21.6; T-53.3 (LucVT): xác nhận giao
 * ({@code get_shipping_parameter}, {@code ship_order}) và huỷ đơn ({@code cancel_order}); T-55.1 (LucVT): đánh giá
 * ({@code get_comment}, tạo bằng {@code /api/simulator/shopee/comments}); T-49.2 (LucVT): tạo sản phẩm
 * ({@code upload_image}, {@code add_item}, {@code update_item}, {@code unlist_item}, {@code get_item_base_info}); T-54.1:
 * tự duyệt item, push code 16 ({@link ItemReviewer}); T-52.2: voucher ({@code v2.voucher.*}) và giảm giá sản phẩm
 * ({@code v2.discount.*}).
 * Không gọi API sàn thật. Hub gửi giá/tồn vào đúng path của Shopee; simulator phát đơn bằng push code 3
 * rồi trả chi tiết đơn khi hub gọi get_order_detail. Chat shop là bản giả lập: trang seller chat bị khóa quyền.
 * Hai endpoint phát ({@code /api/simulator/shopee/orders}, {@code /webchat}) luôn trả raw body + chữ ký; gửi kèm
 * {@code "deliver": true} thì simulator tự POST push tới hub ({@link PushDispatcher}).
 */
@RestController
public class OpenApiController {

    /** Thời gian chờ tối đa câu trả lời của shop ở /api/simulator/shopee/webchat (T-21.6). */
    static final long MAX_WAIT_MS = 30_000;
    static final String PRICE_PATH = "/api/v2/product/update_price";
    static final String STOCK_PATH = "/api/v2/product/update_stock";
    static final String ORDER_DETAIL_PATH = "/api/v2/order/get_order_detail";
    static final String SEND_MESSAGE_PATH = "/api/v2/sellerchat/send_message";
    static final String GET_MESSAGE_PATH = "/api/v2/sellerchat/get_message";
    static final String CONVERSATION_LIST_PATH = "/api/v2/sellerchat/get_conversation_list";
    static final String SHIPPING_PARAMETER_PATH = "/api/v2/logistics/get_shipping_parameter";
    static final String SHIP_ORDER_PATH = "/api/v2/logistics/ship_order";
    static final String CANCEL_ORDER_PATH = "/api/v2/order/cancel_order";
    static final String GET_COMMENT_PATH = "/api/v2/product/get_comment";
    static final int COMMENT_PAGE_MAX = 100;
    static final String UPLOAD_IMAGE_PATH = "/api/v2/media_space/upload_image";
    static final String ADD_ITEM_PATH = "/api/v2/product/add_item";
    static final String UPDATE_ITEM_PATH = "/api/v2/product/update_item";
    static final String UNLIST_ITEM_PATH = "/api/v2/product/unlist_item";
    static final String ITEM_BASE_INFO_PATH = "/api/v2/product/get_item_base_info";
    static final String ADD_VOUCHER_PATH = "/api/v2/voucher/add_voucher";
    static final String UPDATE_VOUCHER_PATH = "/api/v2/voucher/update_voucher";
    static final String END_VOUCHER_PATH = "/api/v2/voucher/end_voucher";
    static final String DELETE_VOUCHER_PATH = "/api/v2/voucher/delete_voucher";
    static final String GET_VOUCHER_PATH = "/api/v2/voucher/get_voucher";
    static final String ADD_DISCOUNT_PATH = "/api/v2/discount/add_discount";
    static final String UPDATE_DISCOUNT_PATH = "/api/v2/discount/update_discount";
    static final String ADD_DISCOUNT_ITEM_PATH = "/api/v2/discount/add_discount_item";
    static final String UPDATE_DISCOUNT_ITEM_PATH = "/api/v2/discount/update_discount_item";
    static final String DELETE_DISCOUNT_ITEM_PATH = "/api/v2/discount/delete_discount_item";
    static final String END_DISCOUNT_PATH = "/api/v2/discount/end_discount";
    static final String DELETE_DISCOUNT_PATH = "/api/v2/discount/delete_discount";
    static final String GET_DISCOUNT_PATH = "/api/v2/discount/get_discount";
    /** Khuyến mãi dài 1 giờ – 180 ngày; start_time lệch về quá khứ tối đa 60 s (đồng hồ hub, mạng). */
    static final long PROMOTION_MIN_SECONDS = 3_600;
    static final long PROMOTION_MAX_SECONDS = 180L * 86_400;
    static final long START_GRACE_SECONDS = 60;
    static final int ITEM_NAME_MAX = 120;
    static final int DESCRIPTION_MAX = 3000;
    static final int IMAGE_MAX = 9;
    static final Set<String> ITEM_STATUS_INPUT = Set.of("NORMAL", "UNLIST");
    /** Sàn khoá: shop không ẩn hiện được. BANNED vẫn sửa được để gửi duyệt lại; SHOPEE_DELETE thì không (T-54.1). */
    static final Set<String> BANNED_STATUSES = Set.of("BANNED", "SHOPEE_DELETE");
    /** Địa chỉ lấy hàng mặc định của shop giả lập (get_shipping_parameter → ship_order pickup.address_id). */
    static final long PICKUP_ADDRESS_ID = 200_001L;
    static final int PICKUP_DAYS = 3;
    /** Trạng thái còn huỷ được: trước khi giao cho đơn vị vận chuyển. */
    static final Set<String> CANCELLABLE = Set.of("UNPAID", "READY_TO_SHIP", "PROCESSED");
    static final Set<String> CANCEL_REASONS = Set.of("OUT_OF_STOCK", "CUSTOMER_REQUEST", "UNDELIVERABLE_AREA",
            "COD_NOT_SUPPORTED");
    private static final long SIGN_WINDOW_SECONDS = 300;
    private static final int CHAT_PAGE_DEFAULT = 25;
    private static final int CHAT_PAGE_MAX = 60;

    private final SimProperties properties;
    private final ShopeeStore store;
    private final JsonMapper json;
    private final PushDispatcher pushes;
    private final ItemReviewer reviewer;

    public OpenApiController(SimProperties properties, ShopeeStore store, JsonMapper json, PushDispatcher pushes,
                             ItemReviewer reviewer) {
        this.properties = properties;
        this.store = store;
        this.json = json;
        this.pushes = pushes;
        this.reviewer = reviewer;
    }

    @PostMapping(value = PRICE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updatePrice(@RequestParam("partner_id") long partnerId,
                                            @RequestParam long timestamp,
                                            @RequestParam("access_token") String accessToken,
                                            @RequestParam("shop_id") long shopId,
                                            @RequestParam String sign,
                                            @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(PRICE_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long itemId = requiredLong(body, "item_id");
        JsonNode prices = array(body, "price_list", 50);
        List<Map<String, Object>> success = new ArrayList<>();
        for (JsonNode price : prices) {
            long modelId = number(price, "model_id");
            long originalPrice = wholeVnd(price, "original_price");
            store.savePrice(shopId, itemId, modelId, originalPrice);
            success.add(Map.of("model_id", modelId, "original_price", originalPrice));
        }
        Map<String, Object> response = productOk(Map.of("failure_list", List.of(), "success_list", success));
        return response;
    }

    @PostMapping(value = STOCK_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updateStock(@RequestParam("partner_id") long partnerId,
                                            @RequestParam long timestamp,
                                            @RequestParam("access_token") String accessToken,
                                            @RequestParam("shop_id") long shopId,
                                            @RequestParam String sign,
                                            @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(STOCK_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long itemId = requiredLong(body, "item_id");
        JsonNode models = array(body, "stock_list", 50);
        List<Map<String, Object>> success = new ArrayList<>();
        for (JsonNode model : models) {
            long modelId = number(model, "model_id");
            for (JsonNode location : array(model, "seller_stock", 50)) {
                long stock = requiredLong(location, "stock");
                if (stock < 0) {
                    throw new ShopeeCallException("error_param", "Wrong parameters, detail: stock.");
                }
                String locationId = location.hasNonNull("location_id") ? location.get("location_id").asString() : "-";
                store.saveStock(shopId, itemId, modelId, locationId, stock);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("model_id", modelId);
                row.put("location_id", locationId);
                row.put("stock", stock);
                success.add(row);
            }
        }
        return productOk(Map.of("failure_list", List.of(), "success_list", success));
    }

    @GetMapping(ORDER_DETAIL_PATH)
    public Map<String, Object> getOrderDetail(@RequestParam("partner_id") long partnerId,
                                               @RequestParam long timestamp,
                                               @RequestParam("access_token") String accessToken,
                                               @RequestParam("shop_id") long shopId,
                                               @RequestParam String sign,
                                               @RequestParam("order_sn_list") String orderSnList,
                                               @RequestParam(value = "response_optional_fields", required = false)
                                               String responseOptionalFields) {
        Map<String, Object> rejected = reject(ORDER_DETAIL_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        Set<String> optional = new HashSet<>();
        if (responseOptionalFields != null) {
            for (String field : responseOptionalFields.split(",")) {
                if (!field.isBlank()) {
                    optional.add(field.trim());
                }
            }
        }
        String[] requested = orderSnList.split(",");
        if (requested.length > 50) {
            return error("error_param", "Wrong parameters, detail: order_sn_list limit is 50.");
        }
        List<Map<String, Object>> orders = new ArrayList<>();
        for (String orderSn : requested) {
            String trimmed = orderSn.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            store.order(trimmed).ifPresent(order -> orders.add(orderBody(order, optional)));
        }
        if (orders.isEmpty()) {
            return error("error_param", "The information you queried is not found.");
        }
        return ok(Map.of("order_list", orders));
    }

    /** Một dòng hàng của đơn phát từ bàn điều khiển. Cùng mã item không được lặp trong 1 đơn. */
    private ShopeeStore.OrderLine orderLine(JsonNode item) {
        long quantity = requiredLong(item, "quantity");
        long price = requiredLong(item, "price");
        if (quantity < 1 || price < 0) {
            throw new IllegalArgumentException("Wrong parameters, detail: quantity >= 1, price >= 0.");
        }
        return new ShopeeStore.OrderLine(requiredLong(item, "item_id"), requiredText(item, "item_sku"),
                requiredText(item, "item_name"), (int) quantity, price, item.path("model_name").asString(""),
                item.path("model_sku").asString(""));
    }

    /** Bàn điều khiển tối thiểu: phát một đơn (1 dòng qua field phẳng, hoặc nhiều dòng qua {@code item_list}), ký push code 3, rồi hub lấy chi tiết bằng get_order_detail. */
    @PostMapping(value = "/api/simulator/shopee/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> emitOrder(@RequestBody JsonNode body) {
        long now = Instant.now().getEpochSecond();
        String orderSn = "26" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        int daysToShip = body.has("days_to_ship") ? (int) requiredLong(body, "days_to_ship") : 0;
        List<ShopeeStore.OrderLine> lines = new ArrayList<>();
        if (body.has("item_list")) {
            for (JsonNode item : array(body, "item_list", 50)) {
                lines.add(orderLine(item));
            }
        } else {
            lines.add(orderLine(body));
        }
        if (lines.stream().map(ShopeeStore.OrderLine::itemId).distinct().count() != lines.size()) {
            throw new IllegalArgumentException("Wrong parameters, detail: item_id must not repeat in item_list.");
        }
        String status = body.path("status").asString("READY_TO_SHIP");
        ShopeeStore.Buyer buyer = new ShopeeStore.Buyer(body.path("buyer_user_id").asLong(0),
                body.path("buyer_username").asString(""), body.path("recipient_name").asString(""),
                body.path("recipient_phone").asString("").replaceAll("[^0-9+]", ""));
        // T-59.4: phí ship, voucher của shop, số ngày giao (hub đặt đơn thay khách khi khách nhắn "tạo đơn").
        long shippingFee = body.path("estimated_shipping_fee").asLong(0);
        long voucherFromSeller = body.path("voucher_from_seller").asLong(0);
        long deliveryDays = body.path("delivery_days").asLong(0);
        if (shippingFee < 0 || voucherFromSeller < 0 || deliveryDays < 0 || deliveryDays > 60) {
            throw new IllegalArgumentException(
                    "Wrong parameters, detail: estimated_shipping_fee, voucher_from_seller >= 0, delivery_days 0..60.");
        }
        String voucherCode = body.path("voucher_code").asString("");
        if (voucherCode.length() > 64) {
            throw new IllegalArgumentException("Wrong parameters, detail: voucher_code at most 64 characters.");
        }
        ShopeeStore.Fees fees = new ShopeeStore.Fees(shippingFee, voucherCode, voucherFromSeller,
                deliveryDays > 0 ? now + deliveryDays * 86400L : 0);
        ShopeeStore.Order order = new ShopeeStore.Order(
                orderSn, status, now, body.path("cod").asBoolean(false), body.path("message_to_seller").asString(""),
                daysToShip, now + daysToShip * 86400L, lines, buyer, fees);

        ShopeeStore.Push push = orderStatusPush(orderSn, status, now);
        String raw = push.rawBody();
        String authorization = push.authorization();
        store.saveOrder(properties.shopId(), order, push);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("order_sn", orderSn);
        response.put("total_amount", order.totalAmount());
        response.put("order_url", orderUrl(orderSn));
        response.put("callback_url", properties.pushCallbackUrl());
        response.put("authorization", authorization);
        response.put("raw_body", raw);
        response.put("body", json.readValue(raw, Map.class));
        response.put("delivered_by_simulator", deliver(body, 3, orderSn, raw, authorization));
        return response;
    }

    /**
     * Thông số giao hàng của đơn (T-53.3). Simulator chỉ hỗ trợ pickup: 1 địa chỉ lấy hàng mặc định, khung giờ lấy
     * hàng {@value #PICKUP_DAYS} ngày tới. Chỉ đơn {@code READY_TO_SHIP} mới lấy được.
     */
    @GetMapping(SHIPPING_PARAMETER_PATH)
    public Map<String, Object> getShippingParameter(@RequestParam("partner_id") long partnerId,
                                                    @RequestParam long timestamp,
                                                    @RequestParam("access_token") String accessToken,
                                                    @RequestParam("shop_id") long shopId,
                                                    @RequestParam String sign,
                                                    @RequestParam("order_sn") String orderSn) {
        Map<String, Object> rejected = reject(SHIPPING_PARAMETER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Order order = readyToShip(orderSn);
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("address_id", PICKUP_ADDRESS_ID);
        address.put("region", "VN");
        address.put("state", "TP. Hồ Chí Minh");
        address.put("city", "Quận 1");
        address.put("district", "");
        address.put("town", "");
        address.put("address", "Kho " + properties.shopName());
        address.put("zipcode", "");
        address.put("address_flag", List.of("default_address", "pickup_address"));
        address.put("time_slot_list", pickupSlots(order.updateTime()));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("info_needed", Map.of("dropoff", List.of(), "pickup", List.of("address_id", "pickup_time_id"),
                "non_integrated", List.of()));
        response.put("pickup", Map.of("address_list", List.of(address)));
        return ok(response);
    }

    /**
     * Shop xác nhận giao đơn (T-53.3, US-53). Body {@code {order_sn, pickup: {address_id, pickup_time_id}}}; simulator
     * chỉ nhận pickup. Đơn {@code READY_TO_SHIP} → {@code PROCESSED}, ghi và đẩy push code 3.
     */
    @PostMapping(value = SHIP_ORDER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> shipOrder(@RequestParam("partner_id") long partnerId,
                                         @RequestParam long timestamp,
                                         @RequestParam("access_token") String accessToken,
                                         @RequestParam("shop_id") long shopId,
                                         @RequestParam String sign,
                                         @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(SHIP_ORDER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        String orderSn = requiredText(body, "order_sn");
        ShopeeStore.Order order = readyToShip(orderSn);
        if (body.has("dropoff") || body.has("non_integrated")) {
            throw new ShopeeCallException("logistics.ship_order_type_not_supported",
                    "Simulator chỉ hỗ trợ pickup, xem get_shipping_parameter.info_needed.");
        }
        JsonNode pickup = body.get("pickup");
        if (pickup == null || !pickup.isObject()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing pickup.");
        }
        if (requiredLong(pickup, "address_id") != PICKUP_ADDRESS_ID) {
            throw new ShopeeCallException("logistics.address_not_found", "Pickup address_id is not found.");
        }
        String timeId = requiredText(pickup, "pickup_time_id");
        boolean validSlot = pickupSlots(order.updateTime()).stream().anyMatch(t -> timeId.equals(t.get("pickup_time_id")));
        if (!validSlot) {
            throw new ShopeeCallException("logistics.pickup_time_invalid", "pickup_time_id is invalid.");
        }
        long now = Instant.now().getEpochSecond();
        changeStatus(orderSn, "PROCESSED", now, null, PICKUP_ADDRESS_ID, timeId);
        return ok(Map.of());
    }

    /**
     * Shop huỷ đơn (T-53.3, US-53). Body {@code {order_sn, cancel_reason, item_list?}}; {@code OUT_OF_STOCK} bắt buộc
     * {@code item_list[{item_id, model_id}]} có trong đơn. Chỉ huỷ được trước khi giao cho vận chuyển.
     */
    @PostMapping(value = CANCEL_ORDER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> cancelOrder(@RequestParam("partner_id") long partnerId,
                                           @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId,
                                           @RequestParam String sign,
                                           @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(CANCEL_ORDER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        String orderSn = requiredText(body, "order_sn");
        String reason = requiredText(body, "cancel_reason");
        if (!CANCEL_REASONS.contains(reason)) {
            throw new IllegalArgumentException("Wrong parameters, detail: cancel_reason.");
        }
        ShopeeStore.Order order = store.order(orderSn)
                .orElseThrow(() -> new ShopeeCallException("error_not_found", "Order is not found."));
        if (!CANCELLABLE.contains(order.status())) {
            throw new ShopeeCallException("order.order_status_error",
                    "Order status " + order.status() + " can not be cancelled.");
        }
        if ("OUT_OF_STOCK".equals(reason)) {
            JsonNode items = array(body, "item_list", 50);
            for (JsonNode item : items) {
                if (!order.hasItem(requiredLong(item, "item_id")) || number(item, "model_id") != 0) {
                    throw new IllegalArgumentException("Wrong parameters, detail: item_list item is not in the order.");
                }
            }
        }
        long now = Instant.now().getEpochSecond();
        changeStatus(orderSn, "CANCELLED", now, new ShopeeStore.Cancellation("seller", reason), null, null);
        return ok(Map.of("update_time", now));
    }

    private ShopeeStore.Order readyToShip(String orderSn) {
        ShopeeStore.Order order = store.order(orderSn)
                .orElseThrow(() -> new ShopeeCallException("error_not_found", "Order is not found."));
        if (!"READY_TO_SHIP".equals(order.status())) {
            throw new ShopeeCallException("logistics.order_status_error",
                    "Order status " + order.status() + " is not READY_TO_SHIP.");
        }
        return order;
    }

    /** Khung giờ lấy hàng: mỗi ngày 1 khung, {@code pickup_time_id} = epoch giây của ngày đó (ổn định theo đơn). */
    private static List<Map<String, Object>> pickupSlots(long orderTime) {
        List<Map<String, Object>> slots = new ArrayList<>();
        long day = orderTime - Math.floorMod(orderTime, 86_400L);
        for (int i = 1; i <= PICKUP_DAYS; i++) {
            long date = day + i * 86_400L;
            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("date", date);
            slot.put("time_text", "08:00 - 18:00");
            slot.put("pickup_time_id", Long.toString(date));
            slots.add(slot);
        }
        return slots;
    }

    /** Đổi trạng thái đơn và đẩy push code 3 như Shopee (hub cập nhật theo get_order_detail). */
    private void changeStatus(String orderSn, String status, long now, ShopeeStore.Cancellation cancellation,
                              Long pickupAddressId, String pickupTimeId) {
        ShopeeStore.Push push = orderStatusPush(orderSn, status, now);
        store.changeOrderStatus(properties.shopId(), orderSn, status, now, cancellation, pickupAddressId, pickupTimeId,
                push);
        pushes.dispatch(3, orderSn, push.rawBody(), push.authorization());
    }

    /** Push code 3 (order_status) đã ký, cùng định dạng khi phát đơn. */
    private ShopeeStore.Push orderStatusPush(String orderSn, String status, long now) {
        ObjectNode data = json.createObjectNode();
        data.putArray("items");
        data.put("ordersn", orderSn);
        data.put("status", status);
        data.put("completed_scenario", "COMPLETED".equals(status) ? "NORMAL" : "");
        data.put("update_time", now);
        ObjectNode push = json.createObjectNode();
        push.set("data", data);
        push.put("shop_id", properties.shopId());
        push.put("code", 3);
        push.put("timestamp", now);
        String raw = json.writeValueAsString(push);
        String authorization = ShopeeSign.push(properties.pushCallbackUrl(), raw, properties.partnerKey());
        return new ShopeeStore.Push(orderSn, properties.pushCallbackUrl(), raw, authorization);
    }

    /**
     * Đánh giá sản phẩm (T-55.1, US-55): hub đọc chủ động, Shopee không có push đánh giá. Mới nhất trước; trang đầu
     * {@code cursor} rỗng, trang sau dùng {@code next_cursor}. Field theo bản đề xuất, chưa đối chiếu schema thật.
     */
    @GetMapping(GET_COMMENT_PATH)
    public Map<String, Object> getComment(@RequestParam("partner_id") long partnerId,
                                          @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId,
                                          @RequestParam String sign,
                                          @RequestParam("item_id") long itemId,
                                          @RequestParam(defaultValue = "") String cursor,
                                          @RequestParam(value = "page_size", defaultValue = "50") int pageSize) {
        Map<String, Object> rejected = reject(GET_COMMENT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        if (pageSize < 1 || pageSize > COMMENT_PAGE_MAX) {
            throw new IllegalArgumentException("Wrong parameters, detail: page_size must be between 1 and "
                    + COMMENT_PAGE_MAX + ".");
        }
        Long before = null;
        if (!cursor.isBlank()) {
            try {
                before = Long.parseLong(cursor.trim());
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Wrong parameters, detail: cursor.");
            }
        }
        List<ShopeeStore.Comment> rows = store.comments(itemId, before, pageSize);
        boolean more = rows.size() > pageSize;
        List<ShopeeStore.Comment> page = more ? rows.subList(0, pageSize) : rows;
        List<Map<String, Object>> list = new ArrayList<>();
        for (ShopeeStore.Comment c : page) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("comment_id", c.commentId());
            row.put("comment", c.comment());
            row.put("rating_star", c.ratingStar());
            row.put("buyer_username", c.buyerUsername());
            row.put("order_sn", c.orderSn() == null ? "" : c.orderSn());
            row.put("item_id", c.itemId());
            row.put("model_id", c.modelId());
            row.put("create_time", c.createTime());
            list.add(row);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("more", more);
        response.put("next_cursor", more ? Long.toString(page.getLast().commentId()) : "");
        response.put("item_comment_list", list);
        return ok(response);
    }

    /**
     * Tạo đánh giá. Không phải API Shopee. Body {@code {item_id, rating_star, comment?, order_sn?, buyer_username?,
     * model_id?}}; có {@code order_sn} thì đơn phải có thật và chứa {@code item_id}, thiếu tên người mua thì lấy của đơn.
     */
    @PostMapping(value = "/api/simulator/shopee/comments", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> emitComment(@RequestBody JsonNode body) {
        long itemId = requiredLong(body, "item_id");
        long star = requiredLong(body, "rating_star");
        if (star < 1 || star > 5) {
            throw new IllegalArgumentException("Wrong parameters, detail: rating_star must be between 1 and 5.");
        }
        String comment = body.path("comment").asString("").strip();
        if (comment.length() > 1000) {
            throw new IllegalArgumentException("Wrong parameters, detail: comment is too long.");
        }
        String orderSn = body.path("order_sn").asString("").strip();
        String buyer = body.path("buyer_username").asString("").strip();
        if (!orderSn.isEmpty()) {
            ShopeeStore.Order order = store.order(orderSn)
                    .orElseThrow(() -> new ShopeeCallException("error_not_found", "Order is not found."));
            if (!order.hasItem(itemId)) {
                throw new IllegalArgumentException("Wrong parameters, detail: item_id is not in the order.");
            }
            if (buyer.isEmpty()) {
                buyer = order.buyer().buyerUsername();
            }
        }
        ShopeeStore.Comment saved = store.saveComment(properties.shopId(), itemId, body.path("model_id").asLong(0),
                orderSn.isEmpty() ? null : orderSn, buyer, (int) star, comment, Instant.now().getEpochSecond());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("comment_id", saved.commentId());
        response.put("item_id", saved.itemId());
        response.put("order_sn", orderSn);
        response.put("buyer_username", saved.buyerUsername());
        response.put("rating_star", saved.ratingStar());
        response.put("create_time", saved.createTime());
        return response;
    }

    /**
     * Khách nhắn vào shop. Không phải API Shopee: tạo tin và trả raw body webchat_push code 10.
     * Path không dùng /messages vì path đó thuộc simulator bench.
     * <p>T-21.6: {@code "deliver": true, "wait_ms": N} thì đẩy push rồi chờ tối đa N ms (≤ {@value #MAX_WAIT_MS}) tới khi
     * shop trả lời qua send_message; có thì kèm {@code reply} (dạng tin của get_message) và {@code reply_latency_ms}.
     */
    @PostMapping(value = "/api/simulator/shopee/webchat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> emitWebchat(@RequestBody JsonNode body) {
        long buyerId = requiredLong(body, "from_id");
        String buyerName = requiredText(body, "from_user_name");
        String messageType = body.path("message_type").asString("text");
        if (messageType.isBlank()) {
            messageType = "text";
        }
        String contentJson = chatContentJson(messageType, body);
        long now = Instant.now().getEpochSecond();
        ShopeeStore.StoredMessage message = store.appendMessage(
                properties.shopId(), buyerId, buyerName, true,
                buyerId, buyerName, properties.shopId(), "",
                messageType, contentJson, "user_chat", now);
        Map<String, Object> response = signedWebchat(message, now);
        long started = System.nanoTime();
        boolean delivered = deliver(body, 10, message.messageId(),
                (String) response.get("raw_body"), (String) response.get("authorization"));
        response.put("delivered_by_simulator", delivered);
        long waitMs = Math.min(Math.max(body.path("wait_ms").asLong(0), 0), MAX_WAIT_MS);
        if (delivered && waitMs > 0) {
            Optional<ShopeeStore.StoredMessage> reply = awaitShopReply(message, waitMs);
            response.put("reply", reply.map(this::messageBody).orElse(null));
            response.put("reply_latency_ms", reply.isPresent() ? (System.nanoTime() - started) / 1_000_000 : null);
        }
        return response;
    }

    private Optional<ShopeeStore.StoredMessage> awaitShopReply(ShopeeStore.StoredMessage buyerMessage, long waitMs) {
        long deadline = System.nanoTime() + waitMs * 1_000_000;
        while (true) {
            Optional<ShopeeStore.StoredMessage> reply = store.shopReplyAfter(buyerMessage.conversationId(),
                    buyerMessage.messageId(), properties.shopId());
            if (reply.isPresent() || System.nanoTime() >= deadline) {
                return reply;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    /** {@code "deliver": true} trong body thì đẩy push tới hub, bất đồng bộ. */
    private boolean deliver(JsonNode body, int code, String ref, String raw, String authorization) {
        if (!body.path("deliver").asBoolean(false)) {
            return false;
        }
        pushes.dispatch(code, ref, raw, authorization);
        return true;
    }

    /** Shop trả lời khách. Bản giả lập của v2.sellerchat.send_message. */
    @PostMapping(value = SEND_MESSAGE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> sendMessage(@RequestParam("partner_id") long partnerId,
                                            @RequestParam long timestamp,
                                            @RequestParam("access_token") String accessToken,
                                            @RequestParam("shop_id") long shopId,
                                            @RequestParam String sign,
                                            @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(SEND_MESSAGE_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long buyerId = requiredLong(body, "to_id");
        String messageType = requiredText(body, "message_type");
        JsonNode content = body.get("content");
        if (content == null || !content.isObject()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing content.");
        }
        String contentJson = chatContentJson(messageType, content);
        long now = Instant.now().getEpochSecond();
        String buyerName = store.buyerName(shopId, buyerId);
        ShopeeStore.StoredMessage message = store.appendMessage(
                shopId, buyerId, "", false,
                shopId, "", buyerId, buyerName,
                messageType, contentJson, "normal", now);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message_id", message.messageId());
        response.put("to_id", buyerId);
        response.put("message_type", messageType);
        response.put("content", json.readValue(contentJson, Map.class));
        response.put("conversation_id", message.conversationId());
        response.put("created_timestamp", now);
        return ok(response);
    }

    @GetMapping(GET_MESSAGE_PATH)
    public Map<String, Object> getMessage(@RequestParam("partner_id") long partnerId,
                                           @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId,
                                           @RequestParam String sign,
                                           @RequestParam("conversation_id") String conversationId,
                                           @RequestParam(value = "page_size", required = false) String pageSize,
                                           @RequestParam(value = "offset", required = false) String offset) {
        Map<String, Object> rejected = reject(GET_MESSAGE_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        if (!store.conversationExists(conversationId)) {
            return error("error_param", "The information you queried is not found.");
        }
        int size = pageSize(pageSize);
        int skip = offset(offset);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (ShopeeStore.StoredMessage message : store.messages(conversationId, size, skip)) {
            messages.add(messageBody(message));
        }
        int next = skip + messages.size();
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("next_offset", next < store.messageCount(conversationId) ? Integer.toString(next) : "");
        return ok(Map.of("messages", messages, "page_result", page));
    }

    @GetMapping(CONVERSATION_LIST_PATH)
    public Map<String, Object> getConversationList(@RequestParam("partner_id") long partnerId,
                                                    @RequestParam long timestamp,
                                                    @RequestParam("access_token") String accessToken,
                                                    @RequestParam("shop_id") long shopId,
                                                    @RequestParam String sign,
                                                    @RequestParam(value = "page_size", required = false) String pageSize,
                                                    @RequestParam(value = "direction", required = false) String direction) {
        Map<String, Object> rejected = reject(CONVERSATION_LIST_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        if (direction != null && !direction.isBlank() && !"latest".equals(direction) && !"older".equals(direction)) {
            return error("error_param", "Wrong parameters, detail: direction.");
        }
        List<Map<String, Object>> conversations = new ArrayList<>();
        for (ShopeeStore.StoredConversation conversation : store.conversations(shopId, pageSize(pageSize))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("conversation_id", conversation.conversationId());
            row.put("to_id", conversation.toId());
            row.put("to_name", conversation.toName());
            row.put("to_avatar", "");
            row.put("shop_id", shopId);
            row.put("unread_count", conversation.unreadCount());
            row.put("pinned", false);
            row.put("last_read_message_id", "");
            row.put("latest_message_id", conversation.latestMessageId());
            row.put("latest_message_type", conversation.latestMessageType());
            row.put("latest_message_content", json.readValue(conversation.latestMessageContent(), Map.class));
            row.put("latest_message_from_id", conversation.latestMessageFromId());
            row.put("last_message_timestamp", conversation.lastMessageTimestamp());
            conversations.add(row);
        }
        Map<String, Object> cursor = new LinkedHashMap<>();
        cursor.put("next_message_time_nano", "");
        cursor.put("conversation_id", "");
        return ok(Map.of("conversations", conversations, "page_result", Map.of("next_cursor", cursor)));
    }

    // ---------- Sản phẩm: upload_image, add_item, update_item, unlist_item, get_item_base_info (T-49.2) ----------

    /**
     * Upload ảnh sản phẩm (multipart, field {@code image}). Trả {@code image_info.image_id} để dùng trong
     * {@code add_item.image.image_id_list}. Simulator nhận JPG/PNG/WEBP tới 10 MB (Shopee thật: JPG/PNG, decisions #73).
     */
    @PostMapping(value = UPLOAD_IMAGE_PATH, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadImage(@RequestParam("partner_id") long partnerId,
                                           @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId,
                                           @RequestParam String sign,
                                           @RequestParam(value = "image", required = false) MultipartFile image)
            throws java.io.IOException {
        Map<String, Object> rejected = reject(UPLOAD_IMAGE_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        if (image == null || image.isEmpty()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing image.");
        }
        byte[] data = image.getBytes();
        String type = imageType(data);
        if (type == null) {
            throw new ShopeeCallException("error_invalid_image", "Image format is not supported, use JPG/PNG.");
        }
        String imageId = "vn-sim-" + UUID.randomUUID().toString().replace("-", "");
        store.saveImage(shopId, imageId, type, data);
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("image_id", imageId);
        info.put("image_url_list", List.of(Map.of("image_url_region", "VN", "image_url", imageUrl(imageId))));
        return ok(Map.of("image_info", info));
    }

    /** Ảnh đã upload, cho trang /ui và {@code image_url_list}. */
    @GetMapping("/sim/media/{imageId}")
    public org.springframework.http.ResponseEntity<byte[]> media(@PathVariable String imageId) {
        return store.image(imageId)
                .map(i -> org.springframework.http.ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(i.contentType())).body(i.data()))
                .orElse(org.springframework.http.ResponseEntity.notFound().build());
    }

    /**
     * Tạo sản phẩm 1 model (không biến thể). Bắt buộc: {@code original_price}, {@code description}, {@code item_name},
     * {@code seller_stock[{stock}]}, {@code weight}, {@code image.image_id_list}, {@code category_id},
     * {@code logistic_info[]}. Giá, tồn ghi vào model 0 / kho mặc định như update_price, update_stock.
     */
    @PostMapping(value = ADD_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> addItem(@RequestParam("partner_id") long partnerId,
                                       @RequestParam long timestamp,
                                       @RequestParam("access_token") String accessToken,
                                       @RequestParam("shop_id") long shopId,
                                       @RequestParam String sign,
                                       @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(ADD_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long price = wholeVnd(body, "original_price");
        if (price <= 0) {
            throw new ShopeeCallException("error_invalid_price", "original_price must be greater than 0.");
        }
        JsonNode stocks = array(body, "seller_stock", 1);
        long stock = requiredLong(stocks.get(0), "stock");
        if (stock < 0) {
            throw new IllegalArgumentException("Wrong parameters, detail: seller_stock.stock.");
        }
        array(body, "logistic_info", 20);
        String status = body.path("item_status").asString("NORMAL");
        if (!ITEM_STATUS_INPUT.contains(status)) {
            throw new IllegalArgumentException("Wrong parameters, detail: item_status must be NORMAL or UNLIST.");
        }
        ShopeeStore.ItemContent content = itemContent(shopId, body, true);
        long itemId = store.createItem(shopId, content, status, price, stock);
        reviewer.submit(itemId, 1);
        return ok(itemBody(store.itemDetail(shopId, itemId).orElseThrow()));
    }

    /**
     * Sửa nội dung sản phẩm; field nào không gửi thì giữ nguyên. Giá, tồn sửa bằng update_price / update_stock,
     * ẩn/hiện bằng unlist_item.
     */
    @PostMapping(value = UPDATE_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updateItem(@RequestParam("partner_id") long partnerId,
                                          @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId,
                                          @RequestParam String sign,
                                          @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(UPDATE_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long itemId = requiredLong(body, "item_id");
        for (String field : List.of("original_price", "seller_stock", "item_status")) {
            if (body.has(field)) {
                throw new IllegalArgumentException("Wrong parameters, detail: " + field
                        + " can not be updated by update_item.");
            }
        }
        ShopeeStore.ItemDetail current = existingItem(shopId, itemId);
        if ("SHOPEE_DELETE".equals(current.itemStatus())) {
            throw new ShopeeCallException("product.error_item_status", "Item status " + current.itemStatus()
                    + " can not be updated.");
        }
        // Sửa (kể cả item BANNED, để shop sửa vi phạm) thì gửi duyệt lại (T-54.1).
        int version = store.updateItem(shopId, itemId, itemContent(shopId, body, false)).orElseThrow();
        reviewer.submit(itemId, version);
        return ok(itemBody(store.itemDetail(shopId, itemId).orElseThrow()));
    }

    /** Ẩn ({@code unlist: true} → UNLIST) hoặc hiện lại (→ NORMAL) tối đa 50 item. Item bị khoá thì vào failure_list. */
    @PostMapping(value = UNLIST_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> unlistItem(@RequestParam("partner_id") long partnerId,
                                          @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId,
                                          @RequestParam String sign,
                                          @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(UNLIST_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        List<Map<String, Object>> success = new ArrayList<>();
        List<Map<String, Object>> failure = new ArrayList<>();
        for (JsonNode row : array(body, "item_list", 50)) {
            long itemId = requiredLong(row, "item_id");
            JsonNode unlistNode = row.get("unlist");
            if (unlistNode == null || !unlistNode.isBoolean()) {
                throw new IllegalArgumentException("Wrong parameters, detail: missing unlist.");
            }
            boolean unlist = unlistNode.asBoolean();
            var item = store.itemDetail(shopId, itemId);
            String reason = item.isEmpty() ? "item not found"
                    : BANNED_STATUSES.contains(item.get().itemStatus())
                    ? "item status " + item.get().itemStatus() + " can not be changed" : null;
            if (reason != null) {
                failure.add(Map.of("item_id", itemId, "failed_reason", reason));
                continue;
            }
            store.setListedStatus(shopId, itemId, unlist ? "UNLIST" : "NORMAL");
            success.add(Map.of("item_id", itemId, "unlist", unlist));
        }
        return productOk(Map.of("failure_list", failure, "success_list", success));
    }

    /** Thông tin cơ bản của tối đa 50 item ({@code item_id_list} cách nhau dấu phẩy). Item không có thì bỏ qua. */
    @GetMapping(ITEM_BASE_INFO_PATH)
    public Map<String, Object> getItemBaseInfo(@RequestParam("partner_id") long partnerId,
                                               @RequestParam long timestamp,
                                               @RequestParam("access_token") String accessToken,
                                               @RequestParam("shop_id") long shopId,
                                               @RequestParam String sign,
                                               @RequestParam("item_id_list") String itemIdList) {
        Map<String, Object> rejected = reject(ITEM_BASE_INFO_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        String[] ids = itemIdList.split(",");
        if (ids.length > 50) {
            throw new IllegalArgumentException("Wrong parameters, detail: item_id_list limit is 50.");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (String raw : ids) {
            if (raw.isBlank()) {
                continue;
            }
            long itemId;
            try {
                itemId = Long.parseLong(raw.trim());
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Wrong parameters, detail: item_id_list.");
            }
            store.itemDetail(shopId, itemId).ifPresent(item -> items.add(itemBody(item)));
        }
        return ok(Map.of("item_list", items));
    }

    /**
     * Ép kết quả duyệt (không có trên Shopee, T-54.1): {@code {item_status: NORMAL|BANNED|SHOPEE_DELETE, reasons?[]}}.
     * Phát push code 16 ngay, huỷ kết luận tự động đang chờ.
     */
    @PostMapping(value = "/api/simulator/shopee/items/{itemId}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> forceReview(@PathVariable long itemId, @RequestBody JsonNode body) {
        String status = requiredText(body, "item_status");
        if (!Set.of("NORMAL", "BANNED", "SHOPEE_DELETE").contains(status)) {
            throw new IllegalArgumentException("item_status phải là NORMAL, BANNED hoặc SHOPEE_DELETE");
        }
        List<String> reasons = new ArrayList<>();
        body.path("reasons").forEach(r -> reasons.add(r.asString()));
        ShopeeStore.ReviewResult result = reviewer.force(itemId, status, reasons)
                .orElseThrow(() -> new IllegalArgumentException("Shopee chưa có item " + itemId));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("item_id", result.itemId());
        response.put("item_status", result.itemStatus());
        response.put("item_status_details", json.readValue(result.itemStatusDetails(), List.class));
        return response;
    }

    private ShopeeStore.ItemDetail existingItem(long shopId, long itemId) {
        return store.itemDetail(shopId, itemId)
                .orElseThrow(() -> new ShopeeCallException("error_item_not_found", "Item " + itemId + " is not found."));
    }

    /** Đọc + kiểm field nội dung. {@code required} = add_item (thiếu là lỗi); update_item thì field nào có mới kiểm. */
    private ShopeeStore.ItemContent itemContent(long shopId, JsonNode body, boolean required) {
        String name = null;
        if (required || body.has("item_name")) {
            name = requiredText(body, "item_name").strip();
            if (name.length() > ITEM_NAME_MAX) {
                throw new ShopeeCallException("product.error_item_name_length",
                        "item_name length must be at most " + ITEM_NAME_MAX + ".");
            }
        }
        String description = null;
        if (required || body.has("description")) {
            description = requiredText(body, "description");
            if (description.length() > DESCRIPTION_MAX) {
                throw new ShopeeCallException("product.error_description_length",
                        "description length must be at most " + DESCRIPTION_MAX + ".");
            }
        }
        Long categoryId = null;
        if (required || body.has("category_id")) {
            categoryId = requiredLong(body, "category_id");
            if (categoryId <= 0) {
                throw new ShopeeCallException("product.error_category", "category_id is invalid.");
            }
        }
        java.math.BigDecimal weight = null;
        if (required || body.has("weight")) {
            JsonNode value = body.get("weight");
            if (value == null || !value.isNumber() || value.asDouble() <= 0) {
                throw new IllegalArgumentException("Wrong parameters, detail: weight must be greater than 0 (kg).");
            }
            weight = value.decimalValue();
        }
        List<String> imageIds = null;
        if (required || body.has("image")) {
            JsonNode image = body.get("image");
            JsonNode list = array(image == null ? json.createObjectNode() : image, "image_id_list", IMAGE_MAX);
            imageIds = new ArrayList<>();
            for (JsonNode id : list) {
                imageIds.add(id.asString());
            }
            List<String> missing = store.missingImages(shopId, imageIds);
            if (!missing.isEmpty()) {
                throw new ShopeeCallException("product.error_image_not_found", "Image " + missing + " is not found.");
            }
        }
        String sku = body.has("item_sku") ? body.get("item_sku").asString("") : (required ? "" : null);
        if (sku != null && sku.length() > 100) {
            throw new IllegalArgumentException("Wrong parameters, detail: item_sku length must be at most 100.");
        }
        String brand = body.has("brand") ? body.get("brand").path("original_brand_name").asString("")
                : (required ? "" : null);
        return new ShopeeStore.ItemContent(sku, name, description, categoryId, brand, weight, imageIds);
    }

    private Map<String, Object> itemBody(ShopeeStore.ItemDetail item) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("item_id", item.itemId());
        body.put("category_id", item.categoryId() == null ? 0 : item.categoryId());
        body.put("item_name", item.itemName());
        body.put("description", item.description());
        body.put("item_sku", item.itemSku() == null ? "" : item.itemSku());
        body.put("create_time", item.createTime());
        body.put("update_time", item.updateTime());
        Map<String, Object> price = new LinkedHashMap<>();
        price.put("currency", "VND");
        price.put("original_price", item.originalPrice() == null ? 0 : item.originalPrice());
        price.put("current_price", item.originalPrice() == null ? 0 : item.originalPrice());
        body.put("price_info", List.of(price));
        body.put("stock_info_v2", Map.of("seller_stock", List.of(Map.of("location_id", "-",
                "stock", item.stock() == null ? 0 : item.stock()))));
        body.put("image", Map.of("image_id_list", item.imageIds(),
                "image_url_list", item.imageIds().stream().map(this::imageUrl).toList()));
        body.put("weight", item.weight() == null ? "0" : item.weight().toPlainString());
        body.put("item_status", item.itemStatus());
        // Không có trong get_item_base_info thật: lý do vi phạm lần duyệt gần nhất, để /ui và hub fallback đọc (T-54.1).
        body.put("item_status_details", json.readValue(item.itemStatusDetails(), List.class));
        body.put("has_model", false);
        body.put("brand", Map.of("brand_id", 0, "original_brand_name", item.brandName() == null ? "" : item.brandName()));
        return body;
    }

    private String imageUrl(String imageId) {
        return org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/sim/media/").path(imageId).toUriString();
    }

    /** Nhận dạng ảnh theo magic bytes, không tin Content-Type client gửi. */
    static String imageType(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return "image/png";
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    // ---------- Khuyến mãi: v2.voucher.*, v2.discount.* (T-52.2) ----------

    /**
     * Tạo voucher shop. Simulator nhận {@code voucher_type = 1} (cả shop), {@code reward_type = 1} (giảm số tiền).
     * Mã 1–20 ký tự A-Z0-9, không trùng voucher đang chạy / sắp chạy; {@code start_time} không trong quá khứ,
     * dài 1 giờ – 180 ngày.
     */
    @PostMapping(value = ADD_VOUCHER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> addVoucher(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                          @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(ADD_VOUCHER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long now = Instant.now().getEpochSecond();
        int voucherType = (int) requiredLong(body, "voucher_type");
        int rewardType = (int) requiredLong(body, "reward_type");
        if (voucherType != 1) {
            throw new ShopeeCallException("voucher.error_voucher_type", "Simulator chỉ hỗ trợ voucher_type = 1 (shop voucher).");
        }
        if (rewardType != 1) {
            throw new ShopeeCallException("voucher.error_reward_type", "Simulator chỉ hỗ trợ reward_type = 1 (fix amount).");
        }
        ShopeeStore.Voucher v = new ShopeeStore.Voucher(0, voucherName(requiredText(body, "voucher_name")),
                voucherCode(requiredText(body, "voucher_code")), voucherType, rewardType,
                positiveVnd(body, "discount_amount"), body.has("min_basket_price") ? wholeVnd(body, "min_basket_price") : 0,
                usageQuantity(requiredLong(body, "usage_quantity")), requiredLong(body, "start_time"),
                requiredLong(body, "end_time"), false);
        checkPeriod(v.startTime(), v.endTime(), now, false, "voucher");
        checkVoucher(shopId, v, 0, now);
        return ok(Map.of("voucher_id", store.createVoucher(shopId, v)));
    }

    /** Sửa voucher. Đang chạy thì không đổi {@code start_time}, mã; đã kết thúc thì không sửa được. */
    @PostMapping(value = UPDATE_VOUCHER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updateVoucher(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                             @RequestParam("access_token") String accessToken,
                                             @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                             @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(UPDATE_VOUCHER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long now = Instant.now().getEpochSecond();
        ShopeeStore.Voucher cur = existingVoucher(shopId, requiredLong(body, "voucher_id"));
        String status = cur.status(now);
        if ("expired".equals(status)) {
            throw new ShopeeCallException("voucher.error_status", "Voucher đã kết thúc, không sửa được.");
        }
        boolean ongoing = "ongoing".equals(status);
        long start = body.has("start_time") ? requiredLong(body, "start_time") : cur.startTime();
        String code = body.has("voucher_code") ? voucherCode(requiredText(body, "voucher_code")) : cur.voucherCode();
        if (ongoing && (start != cur.startTime() || !code.equals(cur.voucherCode()))) {
            throw new ShopeeCallException("voucher.error_ongoing_update",
                    "Voucher đang chạy, không đổi được start_time, voucher_code.");
        }
        ShopeeStore.Voucher v = new ShopeeStore.Voucher(cur.voucherId(),
                body.has("voucher_name") ? voucherName(requiredText(body, "voucher_name")) : cur.voucherName(),
                code, cur.voucherType(), cur.rewardType(),
                body.has("discount_amount") ? positiveVnd(body, "discount_amount") : cur.discountAmount(),
                body.has("min_basket_price") ? wholeVnd(body, "min_basket_price") : cur.minBasketPrice(),
                body.has("usage_quantity") ? usageQuantity(requiredLong(body, "usage_quantity")) : cur.usageQuantity(),
                start, body.has("end_time") ? requiredLong(body, "end_time") : cur.endTime(), false);
        checkPeriod(v.startTime(), v.endTime(), now, ongoing, "voucher");
        checkVoucher(shopId, v, v.voucherId(), now);
        store.saveVoucher(shopId, v);
        return ok(Map.of("voucher_id", v.voucherId()));
    }

    /** Kết thúc sớm voucher đang chạy. */
    @PostMapping(value = END_VOUCHER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> endVoucher(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                          @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(END_VOUCHER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Voucher v = existingVoucher(shopId, requiredLong(body, "voucher_id"));
        requireStatus(v.status(Instant.now().getEpochSecond()), "ongoing", "voucher.error_status");
        store.saveVoucher(shopId, new ShopeeStore.Voucher(v.voucherId(), v.voucherName(), v.voucherCode(),
                v.voucherType(), v.rewardType(), v.discountAmount(), v.minBasketPrice(), v.usageQuantity(),
                v.startTime(), v.endTime(), true));
        return ok(Map.of("voucher_id", v.voucherId()));
    }

    /** Xoá voucher chưa chạy. */
    @PostMapping(value = DELETE_VOUCHER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> deleteVoucher(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                             @RequestParam("access_token") String accessToken,
                                             @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                             @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(DELETE_VOUCHER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Voucher v = existingVoucher(shopId, requiredLong(body, "voucher_id"));
        requireStatus(v.status(Instant.now().getEpochSecond()), "upcoming", "voucher.error_status");
        store.deleteVoucher(shopId, v.voucherId());
        return ok(Map.of("voucher_id", v.voucherId()));
    }

    @GetMapping(GET_VOUCHER_PATH)
    public Map<String, Object> getVoucher(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                          @RequestParam("access_token") String accessToken,
                                          @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                          @RequestParam("voucher_id") long voucherId) {
        Map<String, Object> rejected = reject(GET_VOUCHER_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        return ok(voucherBody(existingVoucher(shopId, voucherId), Instant.now().getEpochSecond()));
    }

    /** Tạo chương trình giảm giá sản phẩm. Dài 1 giờ – 180 ngày; không bắt đầu trong quá khứ. */
    @PostMapping(value = ADD_DISCOUNT_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> addDiscount(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                           @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(ADD_DISCOUNT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        String name = discountName(requiredText(body, "discount_name"));
        long start = requiredLong(body, "start_time");
        long end = requiredLong(body, "end_time");
        checkPeriod(start, end, Instant.now().getEpochSecond(), false, "discount");
        return ok(Map.of("discount_id", store.createDiscount(shopId, name, start, end)));
    }

    /** Sửa tên / thời gian. Đang chạy thì không đổi {@code start_time}; đã kết thúc thì không sửa được. */
    @PostMapping(value = UPDATE_DISCOUNT_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updateDiscount(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                              @RequestParam("access_token") String accessToken,
                                              @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                              @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(UPDATE_DISCOUNT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        long now = Instant.now().getEpochSecond();
        ShopeeStore.Discount cur = existingDiscount(shopId, requiredLong(body, "discount_id"));
        String status = cur.status(now);
        if ("expired".equals(status)) {
            throw new ShopeeCallException("discount.error_status", "Discount đã kết thúc, không sửa được.");
        }
        boolean ongoing = "ongoing".equals(status);
        long start = body.has("start_time") ? requiredLong(body, "start_time") : cur.startTime();
        if (ongoing && start != cur.startTime()) {
            throw new ShopeeCallException("discount.error_ongoing_update", "Discount đang chạy, không đổi được start_time.");
        }
        long end = body.has("end_time") ? requiredLong(body, "end_time") : cur.endTime();
        checkPeriod(start, end, now, ongoing, "discount");
        String name = body.has("discount_name") ? discountName(requiredText(body, "discount_name")) : cur.discountName();
        store.saveDiscount(shopId, new ShopeeStore.Discount(cur.discountId(), name, start, end, false));
        return ok(Map.of("discount_id", cur.discountId()));
    }

    /** Thêm item vào discount. Lỗi từng item nằm trong {@code error_list}, item hợp lệ vẫn được ghi. */
    @PostMapping(value = ADD_DISCOUNT_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> addDiscountItem(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                               @RequestParam("access_token") String accessToken,
                                               @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                               @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(ADD_DISCOUNT_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        return rejected != null ? rejected : saveDiscountItems(shopId, body, false);
    }

    /** Sửa giá / giới hạn mua của item đã có trong discount. */
    @PostMapping(value = UPDATE_DISCOUNT_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> updateDiscountItem(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                                  @RequestParam("access_token") String accessToken,
                                                  @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                                  @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(UPDATE_DISCOUNT_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        return rejected != null ? rejected : saveDiscountItems(shopId, body, true);
    }

    /** Bỏ 1 item khỏi discount. */
    @PostMapping(value = DELETE_DISCOUNT_ITEM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> deleteDiscountItem(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                                  @RequestParam("access_token") String accessToken,
                                                  @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                                  @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(DELETE_DISCOUNT_ITEM_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Discount d = existingDiscount(shopId, requiredLong(body, "discount_id"));
        if ("expired".equals(d.status(Instant.now().getEpochSecond()))) {
            throw new ShopeeCallException("discount.error_status", "Discount đã kết thúc, không sửa được.");
        }
        long itemId = requiredLong(body, "item_id");
        List<Map<String, Object>> errors = new ArrayList<>();
        if (!store.deleteDiscountItem(d.discountId(), itemId)) {
            errors.add(Map.of("item_id", itemId, "model_id", 0, "fail_message", "Item không có trong discount."));
        }
        return ok(Map.of("discount_id", d.discountId(), "error_list", errors));
    }

    /** Kết thúc sớm discount đang chạy. */
    @PostMapping(value = END_DISCOUNT_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> endDiscount(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                           @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(END_DISCOUNT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Discount d = existingDiscount(shopId, requiredLong(body, "discount_id"));
        requireStatus(d.status(Instant.now().getEpochSecond()), "ongoing", "discount.error_status");
        store.saveDiscount(shopId, new ShopeeStore.Discount(d.discountId(), d.discountName(), d.startTime(),
                d.endTime(), true));
        return ok(Map.of("discount_id", d.discountId(), "modify_time", Instant.now().getEpochSecond()));
    }

    /** Xoá discount chưa chạy. */
    @PostMapping(value = DELETE_DISCOUNT_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> deleteDiscount(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                              @RequestParam("access_token") String accessToken,
                                              @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                              @RequestBody JsonNode body) {
        Map<String, Object> rejected = reject(DELETE_DISCOUNT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        ShopeeStore.Discount d = existingDiscount(shopId, requiredLong(body, "discount_id"));
        requireStatus(d.status(Instant.now().getEpochSecond()), "upcoming", "discount.error_status");
        store.deleteDiscount(shopId, d.discountId());
        return ok(Map.of("discount_id", d.discountId(), "modify_time", Instant.now().getEpochSecond()));
    }

    @GetMapping(GET_DISCOUNT_PATH)
    public Map<String, Object> getDiscount(@RequestParam("partner_id") long partnerId, @RequestParam long timestamp,
                                           @RequestParam("access_token") String accessToken,
                                           @RequestParam("shop_id") long shopId, @RequestParam String sign,
                                           @RequestParam("discount_id") long discountId) {
        Map<String, Object> rejected = reject(GET_DISCOUNT_PATH, partnerId, timestamp, accessToken, shopId, sign);
        if (rejected != null) {
            return rejected;
        }
        return ok(discountBody(existingDiscount(shopId, discountId), Instant.now().getEpochSecond()));
    }

    /** Voucher và discount của shop, mới trước (không có trên Shopee; cho /ui và kiểm tra). */
    @GetMapping("/sim/ui/promotions")
    public Map<String, Object> promotions() {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("vouchers", store.vouchers(properties.shopId()).stream().map(v -> voucherBody(v, now)).toList());
        out.put("discounts", store.discounts(properties.shopId()).stream().map(d -> discountBody(d, now)).toList());
        return out;
    }

    private Map<String, Object> saveDiscountItems(long shopId, JsonNode body, boolean update) {
        long now = Instant.now().getEpochSecond();
        ShopeeStore.Discount d = existingDiscount(shopId, requiredLong(body, "discount_id"));
        if ("expired".equals(d.status(now))) {
            throw new ShopeeCallException("discount.error_status", "Discount đã kết thúc, không sửa được.");
        }
        Set<Long> current = new HashSet<>();
        store.discountItems(d.discountId()).forEach(i -> current.add(i.itemId()));
        List<Map<String, Object>> errors = new ArrayList<>();
        int count = 0;
        for (JsonNode row : array(body, "item_list", 50)) {
            long itemId = requiredLong(row, "item_id");
            String fail = null;
            Optional<ShopeeStore.ItemDetail> item = store.itemDetail(shopId, itemId);
            long price = number(row, "item_promotion_price");
            if (item.isEmpty()) {
                fail = "Item không có.";
            } else if (update != current.contains(itemId)) {
                fail = update ? "Item chưa có trong discount." : "Item đã có trong discount.";
            } else if (price <= 0 || item.get().originalPrice() == null || price >= item.get().originalPrice()) {
                fail = "item_promotion_price phải > 0 và nhỏ hơn giá gốc.";
            } else if (row.has("model_list") && !row.get("model_list").isEmpty()) {
                fail = "Simulator chỉ hỗ trợ item không biến thể (không gửi model_list).";
            } else if (!update) {
                Optional<Long> other = store.overlappingDiscount(itemId, d.discountId(), d.startTime(), d.endTime(), now);
                if (other.isPresent()) {
                    fail = "Item đang ở discount " + other.get() + " cùng thời gian.";
                }
            }
            if (fail != null) {
                errors.add(Map.of("item_id", itemId, "model_id", 0, "fail_message", fail));
                continue;
            }
            store.saveDiscountItem(d.discountId(), itemId, price, (int) number(row, "purchase_limit"));
            count++;
        }
        return ok(Map.of("discount_id", d.discountId(), "count", count, "error_list", errors));
    }

    private Map<String, Object> voucherBody(ShopeeStore.Voucher v, long now) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("voucher_id", v.voucherId());
        body.put("voucher_code", v.voucherCode());
        body.put("voucher_name", v.voucherName());
        body.put("voucher_type", v.voucherType());
        body.put("reward_type", v.rewardType());
        body.put("usage_quantity", v.usageQuantity());
        body.put("current_usage", 0);
        body.put("start_time", v.startTime());
        body.put("end_time", v.endTime());
        body.put("discount_amount", v.discountAmount());
        body.put("min_basket_price", v.minBasketPrice());
        body.put("status", v.status(now));
        return body;
    }

    private Map<String, Object> discountBody(ShopeeStore.Discount d, long now) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("discount_id", d.discountId());
        body.put("discount_name", d.discountName());
        body.put("start_time", d.startTime());
        body.put("end_time", d.endTime());
        body.put("status", d.status(now));
        List<Map<String, Object>> items = new ArrayList<>();
        for (ShopeeStore.DiscountItem i : store.discountItems(d.discountId())) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item_id", i.itemId());
            row.put("item_name", i.itemName() == null ? "" : i.itemName());
            row.put("item_original_price", i.originalPrice() == null ? 0 : i.originalPrice());
            row.put("item_promotion_price", i.promotionPrice());
            row.put("purchase_limit", i.purchaseLimit());
            row.put("model_list", List.of());
            items.add(row);
        }
        body.put("item_list", items);
        body.put("more", false);
        return body;
    }

    private ShopeeStore.Voucher existingVoucher(long shopId, long voucherId) {
        return store.voucher(shopId, voucherId)
                .orElseThrow(() -> new ShopeeCallException("voucher.error_not_found", "Voucher " + voucherId + " is not found."));
    }

    private ShopeeStore.Discount existingDiscount(long shopId, long discountId) {
        return store.discount(shopId, discountId)
                .orElseThrow(() -> new ShopeeCallException("discount.error_not_found", "Discount " + discountId + " is not found."));
    }

    private void checkVoucher(long shopId, ShopeeStore.Voucher v, long exceptId, long now) {
        if (v.minBasketPrice() > 0 && v.discountAmount() > v.minBasketPrice()) {
            throw new ShopeeCallException("voucher.error_discount_amount", "discount_amount không được lớn hơn min_basket_price.");
        }
        if (store.voucherCodeTaken(shopId, v.voucherCode(), exceptId, now)) {
            throw new ShopeeCallException("voucher.error_code_duplicate", "voucher_code " + v.voucherCode() + " đã được dùng.");
        }
    }

    /** {@code ongoing}: khuyến mãi đang chạy thì bỏ kiểm "không bắt đầu trong quá khứ". */
    private static void checkPeriod(long start, long end, long now, boolean ongoing, String kind) {
        if (!ongoing && start < now - START_GRACE_SECONDS) {
            throw new ShopeeCallException(kind + ".error_start_time", "start_time phải sau thời điểm hiện tại.");
        }
        if (end <= now) {
            throw new ShopeeCallException(kind + ".error_end_time", "end_time phải sau thời điểm hiện tại.");
        }
        if (end - start < PROMOTION_MIN_SECONDS || end - start > PROMOTION_MAX_SECONDS) {
            throw new ShopeeCallException(kind + ".error_time_range", "Thời gian khuyến mãi phải từ 1 giờ tới 180 ngày.");
        }
    }

    private static void requireStatus(String status, String expected, String error) {
        if (!expected.equals(status)) {
            throw new ShopeeCallException(error, "Trạng thái " + status + ", cần " + expected + ".");
        }
    }

    private static String voucherName(String name) {
        if (name.length() > 100) {
            throw new IllegalArgumentException("Wrong parameters, detail: voucher_name length must be at most 100.");
        }
        return name;
    }

    private static String discountName(String name) {
        if (name.length() > 100) {
            throw new IllegalArgumentException("Wrong parameters, detail: discount_name length must be at most 100.");
        }
        return name;
    }

    private static String voucherCode(String code) {
        if (!code.matches("[A-Z0-9]{1,20}")) {
            throw new ShopeeCallException("voucher.error_voucher_code", "voucher_code phải 1-20 ký tự A-Z, 0-9.");
        }
        return code;
    }

    private static int usageQuantity(long value) {
        if (value < 1 || value > 200_000) {
            throw new IllegalArgumentException("Wrong parameters, detail: usage_quantity must be between 1 and 200000.");
        }
        return (int) value;
    }

    private static long positiveVnd(JsonNode body, String field) {
        long value = wholeVnd(body, field);
        if (value <= 0) {
            throw new ShopeeCallException("error_invalid_price", field + " must be greater than 0.");
        }
        return value;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Map<String, Object> badParam(IllegalArgumentException error) {
        return error("error_param", error.getMessage());
    }

    @ExceptionHandler(ShopeeCallException.class)
    public Map<String, Object> shopeeError(ShopeeCallException error) {
        return error(error.code, error.getMessage());
    }

    /**
     * Trang đơn cho buyer (T-59.4, không có trên sàn thật): dòng hàng, tiền hàng, voucher, phí ship, tổng, ngày giao,
     * kèm link mở thẳng dialog đơn trên /ui.
     */
    @GetMapping("/api/simulator/shopee/orders/{orderSn}")
    public ResponseEntity<Map<String, Object>> orderPage(@PathVariable String orderSn) {
        return store.order(orderSn).map(order -> {
            Map<String, Object> page = orderBody(order, Set.of("item_list", "total_amount", "buyer_user_id",
                    "buyer_username", "recipient_address", "estimated_shipping_fee"));
            ShopeeStore.Fees fees = order.fees() == null ? ShopeeStore.Fees.NONE : order.fees();
            page.put("items_amount", order.itemsAmount());
            page.put("voucher_code", fees.voucherCode());
            page.put("voucher_from_seller", fees.voucherFromSeller());
            page.put("estimated_delivery_date", fees.estimatedDeliveryDate());
            page.put("order_url", orderUrl(order.orderSn()));
            return ResponseEntity.ok(page);
        }).orElse(ResponseEntity.notFound().build());
    }

    private static String orderUrl(String orderSn) {
        return ServletUriComponentsBuilder.fromCurrentContextPath().path("/ui/index.html")
                .fragment("order=" + orderSn).toUriString();
    }

    @GetMapping("/api/simulator/shopee/items/{itemId}")
    public ShopeeStore.Item item(@PathVariable long itemId) {
        return store.item(itemId).orElseThrow(() -> new IllegalArgumentException("Shopee chưa nhận item " + itemId));
    }

    /** {@code 0909123456} -> {@code *******456}. Rỗng thì rỗng. */
    static String maskPhone(String phone) {
        if (phone == null || phone.length() <= 3) {
            return phone == null ? "" : phone;
        }
        return "*".repeat(phone.length() - 3) + phone.substring(phone.length() - 3);
    }

    private Map<String, Object> orderBody(ShopeeStore.Order order, Set<String> optional) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("order_sn", order.orderSn());
        detail.put("region", "VN");
        detail.put("currency", "VND");
        detail.put("cod", order.cod());
        detail.put("order_status", order.status());
        detail.put("message_to_seller", order.messageToSeller());
        detail.put("create_time", order.updateTime());
        detail.put("update_time", order.updateTime());
        detail.put("days_to_ship", order.daysToShip());
        detail.put("ship_by_date", order.shipByDate());
        if (optional.contains("total_amount")) {
            detail.put("total_amount", order.totalAmount());
        }
        if (optional.contains("estimated_shipping_fee")) {
            detail.put("estimated_shipping_fee", order.fees() == null ? 0 : order.fees().estimatedShippingFee());
        }
        ShopeeStore.Buyer buyer = order.buyer();
        if (optional.contains("buyer_user_id")) {
            detail.put("buyer_user_id", buyer.buyerUserId());
        }
        if (optional.contains("buyer_username")) {
            detail.put("buyer_username", buyer.buyerUsername());
        }
        if (optional.contains("recipient_address")) {
            // Shopee che SĐT người nhận; simulator giữ lại 3 số cuối để hub đối chiếu (US-26).
            Map<String, Object> address = new LinkedHashMap<>();
            address.put("name", buyer.recipientName());
            address.put("phone", maskPhone(buyer.recipientPhone()));
            address.put("region", "VN");
            address.put("full_address", "");
            detail.put("recipient_address", address);
        }
        if (optional.contains("cancel_by") || optional.contains("cancel_reason")) {
            store.cancellation(order.orderSn()).ifPresent(c -> {
                if (optional.contains("cancel_by")) {
                    detail.put("cancel_by", c.cancelBy());
                }
                if (optional.contains("cancel_reason")) {
                    detail.put("cancel_reason", c.cancelReason());
                }
            });
        }
        if (optional.contains("item_list")) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (ShopeeStore.OrderLine line : order.lines()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("item_id", line.itemId());
                item.put("item_name", line.itemName());
                item.put("item_sku", line.itemSku());
                item.put("model_id", 0);
                item.put("model_name", line.modelName());
                item.put("model_sku", line.modelSku());
                item.put("model_quantity_purchased", line.quantity());
                item.put("model_original_price", line.price());
                item.put("model_discounted_price", line.price());
                items.add(item);
            }
            detail.put("item_list", items);
        }
        return detail;
    }

    private Map<String, Object> signedWebchat(ShopeeStore.StoredMessage message, long now) {
        ObjectNode content = json.createObjectNode();
        content.put("message_id", message.messageId());
        content.put("shop_id", properties.shopId());
        content.put("request_id", UUID.randomUUID().toString());
        content.put("from_id", message.fromId());
        content.put("from_user_name", message.fromUserName());
        content.put("to_id", message.toId());
        content.put("to_user_name", message.toUserName());
        content.put("message_type", message.messageType());
        content.set("content", json.readTree(message.contentJson()));
        content.put("conversation_id", message.conversationId());
        content.put("created_timestamp", message.createdTimestamp());
        content.put("region", "VN");
        content.put("is_in_chatbot_session", false);
        ObjectNode source = json.createObjectNode();
        if ("item".equals(message.messageType())) {
            source.put("item_id", json.readTree(message.contentJson()).path("item_id").asLong());
        }
        content.set("source_content", source);
        ObjectNode quoted = json.createObjectNode();
        quoted.put("message_id", "");
        content.set("quoted_msg", quoted);
        content.put("sub_account_id", 0);
        content.put("sub_account_name", 0);
        content.put("business_type", 0);
        content.put("to_shop_id", properties.shopId());
        content.put("from_shop_id", 0);
        content.put("status", message.status());

        ObjectNode data = json.createObjectNode();
        data.put("type", "message");
        data.put("region", "VN");
        data.set("content", content);
        ObjectNode push = json.createObjectNode();
        push.put("msg_id", "");
        push.set("data", data);
        push.put("shop_id", properties.shopId());
        push.put("code", 10);
        push.put("timestamp", now);
        String raw = json.writeValueAsString(push);
        String authorization = ShopeeSign.push(properties.pushCallbackUrl(), raw, properties.partnerKey());
        store.saveWebchatPush(message.messageId(), properties.shopId(), properties.pushCallbackUrl(), raw,
                authorization, now);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message_id", message.messageId());
        response.put("conversation_id", message.conversationId());
        response.put("callback_url", properties.pushCallbackUrl());
        response.put("authorization", authorization);
        response.put("raw_body", raw);
        response.put("body", json.readValue(raw, Map.class));
        return response;
    }

    private Map<String, Object> messageBody(ShopeeStore.StoredMessage message) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("message_id", message.messageId());
        row.put("from_id", message.fromId());
        row.put("from_user_name", message.fromUserName());
        row.put("to_id", message.toId());
        row.put("to_user_name", message.toUserName());
        row.put("message_type", message.messageType());
        row.put("content", json.readValue(message.contentJson(), Map.class));
        row.put("conversation_id", message.conversationId());
        row.put("created_timestamp", message.createdTimestamp());
        row.put("region", "VN");
        row.put("status", message.status());
        row.put("business_type", 0);
        return row;
    }

    /** text → content.text, item → content.item_id, order → content.order_sn phải có trong tbl_shopee_order. */
    private String chatContentJson(String messageType, JsonNode fields) {
        ObjectNode content = json.createObjectNode();
        switch (messageType) {
            case "text" -> content.put("text", requiredText(fields, "text"));
            case "item" -> content.put("item_id", requiredLong(fields, "item_id"));
            case "order" -> {
                String orderSn = requiredText(fields, "order_sn");
                if (store.order(orderSn).isEmpty()) {
                    throw new IllegalArgumentException("Wrong parameters, detail: order_sn.");
                }
                content.put("order_sn", orderSn);
            }
            default -> throw new IllegalArgumentException("Wrong parameters, detail: message_type.");
        }
        return json.writeValueAsString(content);
    }

    private static int pageSize(String raw) {
        if (raw == null || raw.isBlank()) {
            return CHAT_PAGE_DEFAULT;
        }
        long value = positive(raw, "page_size");
        if (value > CHAT_PAGE_MAX) {
            throw new IllegalArgumentException("Wrong parameters, detail: page_size.");
        }
        return (int) value;
    }

    private static int offset(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        long value = positive(raw, "offset");
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Wrong parameters, detail: offset.");
        }
        return (int) value;
    }

    private static long positive(String raw, String field) {
        try {
            long value = Long.parseLong(raw);
            if (value < 0 || (field.equals("page_size") && value < 1)) {
                throw new IllegalArgumentException("Wrong parameters, detail: " + field + ".");
            }
            return value;
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("Wrong parameters, detail: " + field + ".");
        }
    }

    private Map<String, Object> reject(String path, long partnerId, long timestamp, String accessToken, long shopId,
                                        String sign) {
        long now = Instant.now().getEpochSecond();
        if (!properties.accessToken().equals(accessToken)) {
            return error("error_auth", "Invalid access_token.");
        }
        if (shopId != properties.shopId()) {
            return error("error_param_shop_id_not_found", "Shop_id is not found.");
        }
        if (partnerId != properties.partnerId()) {
            return error("error_auth", "Invalid partner_id.");
        }
        if (Math.abs(now - timestamp) > SIGN_WINDOW_SECONDS) {
            return error("error_param", "Wrong parameters, detail: timestamp expired.");
        }
        String expected = ShopeeSign.api(Long.toString(partnerId), path, timestamp, accessToken, Long.toString(shopId),
                properties.partnerKey());
        if (!ShopeeSign.equals(expected, sign)) {
            return error("error_sign", "Wrong sign.");
        }
        return null;
    }

    private Map<String, Object> ok(Map<String, Object> response) {
        Map<String, Object> body = envelope("");
        body.put("response", response);
        return body;
    }

    /** update_price và update_stock có thêm warning. get_order_detail không có field này. */
    private Map<String, Object> productOk(Map<String, Object> response) {
        Map<String, Object> body = ok(response);
        body.put("warning", "");
        return body;
    }

    private Map<String, Object> error(String code, String message) {
        Map<String, Object> body = envelope(code);
        body.put("message", message);
        return body;
    }

    private Map<String, Object> envelope(String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", "");
        body.put("request_id", UUID.randomUUID().toString().replace("-", ""));
        return body;
    }

    private static JsonNode array(JsonNode body, String field, int max) {
        JsonNode list = body.get(field);
        if (list == null || !list.isArray() || list.isEmpty() || list.size() > max) {
            throw new IllegalArgumentException("Wrong parameters, detail: " + field + " length must be between 1 and " + max + ".");
        }
        return list;
    }

    private static long requiredLong(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isNumber()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing " + field + ".");
        }
        return value.asLong();
    }

    /** VN chỉ được đặt giá nguyên. SG/MY/BR/MX/PL/ES/AR mới được hai chữ số thập phân. */
    private static long wholeVnd(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isNumber()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing " + field + ".");
        }
        if (value.isFloatingPointNumber() && value.asDouble() != value.asLong()) {
            throw new ShopeeCallException("error_invalid_price", "Invalid price, please use the correct format");
        }
        return value.asLong();
    }

    private static String requiredText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.asString().isBlank()) {
            throw new IllegalArgumentException("Wrong parameters, detail: missing " + field + ".");
        }
        return value.asString();
    }

    private static long number(JsonNode body, String field) {
        JsonNode value = body.get(field);
        return value == null || !value.isNumber() ? 0 : value.asLong();
    }

    static final class ShopeeCallException extends RuntimeException {
        final String code;

        ShopeeCallException(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
