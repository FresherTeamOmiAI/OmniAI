package com.omniai.sim.shopee.api;

import com.omniai.sim.shopee.SimProperties;
import com.omniai.sim.shopee.common.ShopeeSign;
import com.omniai.sim.shopee.push.PushDispatcher;
import com.omniai.sim.shopee.store.ShopeeStore;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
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
 * ({@code get_comment}, tạo bằng {@code /api/simulator/shopee/comments}).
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

    public OpenApiController(SimProperties properties, ShopeeStore store, JsonMapper json, PushDispatcher pushes) {
        this.properties = properties;
        this.store = store;
        this.json = json;
        this.pushes = pushes;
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

    /** Bàn điều khiển tối thiểu: phát một đơn, ký push code 3, rồi hub lấy chi tiết bằng get_order_detail. */
    @PostMapping(value = "/api/simulator/shopee/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> emitOrder(@RequestBody JsonNode body) {
        long now = Instant.now().getEpochSecond();
        String orderSn = "26" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        int daysToShip = body.has("days_to_ship") ? (int) requiredLong(body, "days_to_ship") : 0;
        ShopeeStore.OrderLine line = new ShopeeStore.OrderLine(
                requiredLong(body, "item_id"),
                requiredText(body, "item_sku"),
                requiredText(body, "item_name"),
                (int) requiredLong(body, "quantity"),
                requiredLong(body, "price"),
                body.path("model_name").asString(""),
                body.path("model_sku").asString(""));
        String status = body.path("status").asString("READY_TO_SHIP");
        ShopeeStore.Buyer buyer = new ShopeeStore.Buyer(body.path("buyer_user_id").asLong(0),
                body.path("buyer_username").asString(""), body.path("recipient_name").asString(""),
                body.path("recipient_phone").asString("").replaceAll("[^0-9+]", ""));
        ShopeeStore.Order order = new ShopeeStore.Order(
                orderSn, status, now, body.path("cod").asBoolean(false), body.path("message_to_seller").asString(""),
                daysToShip, now + daysToShip * 86400L, line, buyer);

        ShopeeStore.Push push = orderStatusPush(orderSn, status, now);
        String raw = push.rawBody();
        String authorization = push.authorization();
        store.saveOrder(properties.shopId(), order, push);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("order_sn", orderSn);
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
                if (requiredLong(item, "item_id") != order.line().itemId() || number(item, "model_id") != 0) {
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
            if (order.line().itemId() != itemId) {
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

    @ExceptionHandler(IllegalArgumentException.class)
    public Map<String, Object> badParam(IllegalArgumentException error) {
        return error("error_param", error.getMessage());
    }

    @ExceptionHandler(ShopeeCallException.class)
    public Map<String, Object> shopeeError(ShopeeCallException error) {
        return error(error.code, error.getMessage());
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
        ShopeeStore.OrderLine line = order.line();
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
            detail.put("total_amount", line.price() * line.quantity());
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
            detail.put("item_list", List.of(item));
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
