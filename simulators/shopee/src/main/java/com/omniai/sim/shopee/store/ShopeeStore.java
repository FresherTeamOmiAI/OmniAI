package com.omniai.sim.shopee.store;

import com.omniai.sim.shopee.SimProperties;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Giá, tồn kho, đơn và chat của simulator Shopee, ghi vào các bảng tbl_shopee_* trong database riêng (không phải DB
 * hub). Lịch sử Flyway giữ bảng tbl_shopee_flyway_history như khi simulator còn nằm trong backend. Owner: ChienPX.
 */
@Component
public class ShopeeStore {

    private static final String ALL_TABLES = """
            tbl_shopee_comment, tbl_shopee_webchat_push, tbl_shopee_message, tbl_shopee_conversation,
            tbl_shopee_push, tbl_shopee_order_item, tbl_shopee_order,
            tbl_shopee_seller_stock, tbl_shopee_price_list, tbl_shopee_item, tbl_shopee_image, tbl_shopee_violation_push,
            tbl_shopee_discount_item, tbl_shopee_discount, tbl_shopee_voucher""";

    public record Item(long itemId, Long originalPrice, Long stock) {
    }

    /** Ảnh đã upload (upload_image, T-49.2). */
    public record Image(String imageId, String contentType, byte[] data) {
    }

    /** Nội dung sản phẩm của add_item / update_item (T-49.2). Null = không đổi (update_item). */
    public record ItemContent(String itemSku, String itemName, String description, Long categoryId, String brandName,
                              java.math.BigDecimal weight, List<String> imageIds) {
    }

    /** Chi tiết item cho get_item_base_info. */
    public record ItemDetail(long itemId, String itemSku, String itemName, String itemStatus, String description,
                             Long categoryId, String brandName, java.math.BigDecimal weight, List<String> imageIds,
                             Long originalPrice, Long stock, long createTime, long updateTime, String listedStatus,
                             int reviewVersion, String itemStatusDetails) {
    }

    /** Kết luận duyệt đã ghi (T-54.1). */
    public record ReviewResult(long itemId, String itemStatus, String itemStatusDetails, long updateTime) {
    }

    /** Một item cho trang /ui: giá và tồn của model 0 (sản phẩm không biến thể, kho mặc định). */
    public record ItemView(long itemId, String itemSku, String itemName, String itemStatus, Long originalPrice,
                           Long stock, int models, long createTime, long updateTime) {
    }

    /** Một đơn cho trang /ui, kèm dòng hàng đầu tiên. */
    public record OrderView(String orderSn, String orderStatus, long totalAmount, boolean cod, String messageToSeller,
                            long createTime, long updateTime, OrderLine line) {
    }

    public record Stats(int items, int orders, int conversations, int messages) {
    }

    public record OrderLine(long itemId, String itemSku, String itemName, int quantity, long price, String modelName, String modelSku) {
    }

    /** Người mua và người nhận (V4, US-26). {@code buyerUserId} = 0 khi không có. */
    public record Buyer(long buyerUserId, String buyerUsername, String recipientName, String recipientPhone) {
        public static final Buyer NONE = new Buyer(0, "", "", "");
    }

    /**
     * Phí ship, voucher của shop, ngày giao dự kiến (V10, T-59.4). {@code estimatedDeliveryDate} = 0 khi không có.
     */
    public record Fees(long estimatedShippingFee, String voucherCode, long voucherFromSeller, long estimatedDeliveryDate) {
        public static final Fees NONE = new Fees(0, "", 0, 0);
    }

    /** Đơn có 1..n dòng hàng (T-51.1), thứ tự như lúc phát đơn. */
    public record Order(String orderSn, String status, long updateTime, boolean cod, String messageToSeller,
                        int daysToShip, long shipByDate, List<OrderLine> lines, Buyer buyer, Fees fees) {
        public Order(String orderSn, String status, long updateTime, boolean cod, String messageToSeller,
                     int daysToShip, long shipByDate, List<OrderLine> lines, Buyer buyer) {
            this(orderSn, status, updateTime, cod, messageToSeller, daysToShip, shipByDate, lines, buyer, Fees.NONE);
        }

        public long itemsAmount() {
            return lines.stream().mapToLong(l -> l.price() * l.quantity()).sum();
        }

        /** Tiền hàng - voucher (không quá tiền hàng) + phí ship. */
        public long totalAmount() {
            long items = itemsAmount();
            Fees f = fees == null ? Fees.NONE : fees;
            return items - Math.min(f.voucherFromSeller(), items) + f.estimatedShippingFee();
        }

        public boolean hasItem(long itemId) {
            return lines.stream().anyMatch(l -> l.itemId() == itemId);
        }
    }

    public record Push(String orderSn, String callbackUrl, String rawBody, String authorization) {
    }

    /** Tin chat. messageId và conversationId là chuỗi số, cùng kiểu mẫu webchat_push. */
    public record StoredMessage(String messageId, String conversationId, long fromId, String fromUserName, long toId,
                                String toUserName, String messageType, String contentJson, long createdTimestamp,
                                String status) {
    }

    public record StoredConversation(String conversationId, long toId, String toName, int unreadCount,
                                     String latestMessageId, String latestMessageType, String latestMessageContent,
                                     long latestMessageFromId, long lastMessageTimestamp) {
    }

    private final SimProperties properties;
    private HikariDataSource pool;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;

    public ShopeeStore(SimProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    void open() {
        SimProperties.Datasource database = properties.datasource();
        ensureDatabase(database);
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(database.url());
        dataSource.setUsername(database.username());
        dataSource.setPassword(database.password());
        dataSource.setPoolName("shopee");
        dataSource.setMaximumPoolSize(5);
        Flyway.configure()
                .dataSource(database.url(), database.username(), database.password())
                .locations("classpath:db/shopee")
                .table("tbl_shopee_flyway_history")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
        this.pool = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    public void savePrice(long shopId, long itemId, long modelId, long originalPrice) {
        long now = Instant.now().getEpochSecond();
        transactions.executeWithoutResult(status -> {
            upsertItem(shopId, itemId, null, null, now);
            jdbc.update("""
                    INSERT INTO tbl_shopee_price_list (item_id, model_id, original_price)
                    VALUES (?, ?, ?)
                    ON CONFLICT (item_id, model_id) DO UPDATE SET original_price = EXCLUDED.original_price
                    """, itemId, modelId, originalPrice);
        });
    }

    public void saveStock(long shopId, long itemId, long modelId, String locationId, long stock) {
        long now = Instant.now().getEpochSecond();
        String location = locationId == null || locationId.isEmpty() ? "-" : locationId;
        transactions.executeWithoutResult(status -> {
            upsertItem(shopId, itemId, null, null, now);
            jdbc.update("""
                    INSERT INTO tbl_shopee_seller_stock (item_id, model_id, location_id, stock)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (item_id, model_id, location_id) DO UPDATE SET stock = EXCLUDED.stock
                    """, itemId, modelId, location, stock);
        });
    }

    public Optional<Item> item(long itemId) {
        List<Item> rows = jdbc.query("""
                SELECT i.item_id, p.original_price, s.stock
                FROM tbl_shopee_item i
                LEFT JOIN tbl_shopee_price_list p ON p.item_id = i.item_id AND p.model_id = 0
                LEFT JOIN tbl_shopee_seller_stock s
                    ON s.item_id = i.item_id AND s.model_id = 0 AND s.location_id = '-'
                WHERE i.item_id = ?
                """, (rs, row) -> new Item(rs.getLong("item_id"),
                rs.getObject("original_price") == null ? null : rs.getLong("original_price"),
                rs.getObject("stock") == null ? null : rs.getLong("stock")), itemId);
        return rows.stream().findFirst();
    }

    public void saveOrder(long shopId, Order order, Push push) {
        transactions.executeWithoutResult(status -> {
            for (OrderLine line : order.lines()) {
                upsertItem(shopId, line.itemId(), line.itemSku(), line.itemName(), order.updateTime());
            }
            jdbc.update("""
                    INSERT INTO tbl_shopee_order
                        (order_sn, shop_id, order_status, region, currency, total_amount, create_time, update_time,
                         cod, message_to_seller, days_to_ship, ship_by_date,
                         buyer_user_id, buyer_username, recipient_name, recipient_phone,
                         estimated_shipping_fee, voucher_code, voucher_from_seller, estimated_delivery_date)
                    VALUES (?, ?, ?, 'VN', 'VND', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, order.orderSn(), shopId, order.status(), order.totalAmount(),
                    order.updateTime(), order.updateTime(), order.cod(), order.messageToSeller(),
                    order.daysToShip(), order.shipByDate(),
                    order.buyer().buyerUserId() > 0 ? order.buyer().buyerUserId() : null, order.buyer().buyerUsername(),
                    order.buyer().recipientName(), order.buyer().recipientPhone(),
                    fees(order).estimatedShippingFee(), nz(fees(order).voucherCode()),
                    fees(order).voucherFromSeller(), fees(order).estimatedDeliveryDate());
            for (OrderLine line : order.lines()) {
                jdbc.update("""
                        INSERT INTO tbl_shopee_order_item
                            (order_sn, item_id, item_name, item_sku, model_id, model_quantity_purchased,
                             model_original_price, model_discounted_price, model_name, model_sku)
                        VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?)
                        """, order.orderSn(), line.itemId(), line.itemName(), line.itemSku(),
                        line.quantity(), line.price(), line.price(), line.modelName(), line.modelSku());
            }
            jdbc.update("""
                    INSERT INTO tbl_shopee_push
                        (order_sn, shop_id, code, ordersn, status, completed_scenario, update_time,
                         callback_url, raw_body, "authorization", "timestamp")
                    VALUES (?, ?, 3, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, order.orderSn(), shopId, order.orderSn(), order.status(),
                    "COMPLETED".equals(order.status()) ? "NORMAL" : "", order.updateTime(),
                    push.callbackUrl(), push.rawBody(), push.authorization(), order.updateTime());
        });
    }

    public Optional<Order> order(String orderSn) {
        List<Order> orders = jdbc.query("""
                SELECT order_sn, order_status, update_time, cod, message_to_seller, days_to_ship, ship_by_date,
                       buyer_user_id, buyer_username, recipient_name, recipient_phone,
                       estimated_shipping_fee, voucher_code, voucher_from_seller, estimated_delivery_date
                FROM tbl_shopee_order WHERE order_sn = ?
                """, (rs, row) -> new Order(rs.getString("order_sn"), rs.getString("order_status"),
                rs.getLong("update_time"), rs.getBoolean("cod"), rs.getString("message_to_seller"),
                rs.getInt("days_to_ship"), rs.getLong("ship_by_date"), null,
                new Buyer(rs.getLong("buyer_user_id"), nz(rs.getString("buyer_username")),
                        nz(rs.getString("recipient_name")), nz(rs.getString("recipient_phone"))),
                new Fees(rs.getLong("estimated_shipping_fee"), nz(rs.getString("voucher_code")),
                        rs.getLong("voucher_from_seller"), rs.getLong("estimated_delivery_date"))), orderSn);
        if (orders.isEmpty()) {
            return Optional.empty();
        }
        List<OrderLine> lines = jdbc.query("""
                SELECT item_id, item_sku, item_name, model_quantity_purchased, model_original_price, model_name, model_sku
                FROM tbl_shopee_order_item WHERE order_sn = ? ORDER BY id
                """, (rs, row) -> new OrderLine(rs.getLong("item_id"), rs.getString("item_sku"),
                rs.getString("item_name"), rs.getInt("model_quantity_purchased"),
                rs.getLong("model_original_price"), rs.getString("model_name"), rs.getString("model_sku")), orderSn);
        Order stored = orders.getFirst();
        return Optional.of(new Order(stored.orderSn(), stored.status(), stored.updateTime(), stored.cod(),
                stored.messageToSeller(), stored.daysToShip(), stored.shipByDate(), lines, stored.buyer(),
                stored.fees()));
    }

    private static Fees fees(Order order) {
        return order.fees() == null ? Fees.NONE : order.fees();
    }

    /** Huỷ đơn: người huỷ ({@code seller}/{@code buyer}/{@code system}) và mã lý do. Chưa huỷ thì rỗng. */
    public record Cancellation(String cancelBy, String cancelReason) {
    }

    public Optional<Cancellation> cancellation(String orderSn) {
        return jdbc.query("""
                SELECT cancel_by, cancel_reason FROM tbl_shopee_order WHERE order_sn = ? AND cancel_by IS NOT NULL
                """, (rs, row) -> new Cancellation(rs.getString("cancel_by"), rs.getString("cancel_reason")), orderSn)
                .stream().findFirst();
    }

    /**
     * Shop xác nhận giao (pickup) hoặc huỷ đơn (T-53.3): đổi trạng thái, ghi push code 3 mới trong cùng transaction.
     * {@code cancellation} null khi giao; {@code pickupAddressId}, {@code pickupTimeId} null khi huỷ.
     */
    public void changeOrderStatus(long shopId, String orderSn, String status, long updateTime, Cancellation cancellation,
                                  Long pickupAddressId, String pickupTimeId, Push push) {
        transactions.executeWithoutResult(tx -> {
            jdbc.update("""
                    UPDATE tbl_shopee_order
                    SET order_status = ?, update_time = ?,
                        cancel_by = COALESCE(?, cancel_by), cancel_reason = COALESCE(?, cancel_reason),
                        pickup_address_id = COALESCE(?, pickup_address_id), pickup_time_id = COALESCE(?, pickup_time_id)
                    WHERE order_sn = ?
                    """, status, updateTime, cancellation == null ? null : cancellation.cancelBy(),
                    cancellation == null ? null : cancellation.cancelReason(), pickupAddressId, pickupTimeId, orderSn);
            jdbc.update("""
                    INSERT INTO tbl_shopee_push
                        (order_sn, shop_id, code, ordersn, status, completed_scenario, update_time,
                         callback_url, raw_body, "authorization", "timestamp")
                    VALUES (?, ?, 3, ?, ?, '', ?, ?, ?, ?, ?)
                    """, orderSn, shopId, orderSn, status, updateTime,
                    push.callbackUrl(), push.rawBody(), push.authorization(), updateTime);
        });
    }

    /** Đánh giá sản phẩm (T-55.1, US-55). {@code commentId} tăng dần theo thời điểm tạo. */
    public record Comment(long commentId, long itemId, long modelId, String orderSn, String buyerUsername, int ratingStar,
                          String comment, long createTime) {
    }

    public Comment saveComment(long shopId, long itemId, long modelId, String orderSn, String buyerUsername,
                               int ratingStar, String comment, long createTime) {
        Long id = jdbc.queryForObject("""
                INSERT INTO tbl_shopee_comment
                    (shop_id, item_id, model_id, order_sn, buyer_username, rating_star, comment, create_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING comment_id
                """, Long.class, shopId, itemId, modelId, orderSn, buyerUsername, ratingStar, comment, createTime);
        return new Comment(id, itemId, modelId, orderSn, buyerUsername, ratingStar, comment, createTime);
    }

    /**
     * Đánh giá của 1 sản phẩm, mới nhất trước. {@code beforeId} = con trỏ trang trước ({@code null} = trang đầu).
     * Lấy {@code limit + 1} dòng để biết còn trang sau không.
     */
    public List<Comment> comments(long itemId, Long beforeId, int limit) {
        return jdbc.query("""
                SELECT comment_id, item_id, model_id, order_sn, buyer_username, rating_star, comment, create_time
                FROM tbl_shopee_comment
                WHERE item_id = ? AND (?::bigint IS NULL OR comment_id < ?::bigint)
                ORDER BY comment_id DESC LIMIT ?
                """, (rs, row) -> new Comment(rs.getLong("comment_id"), rs.getLong("item_id"), rs.getLong("model_id"),
                rs.getString("order_sn"), rs.getString("buyer_username"), rs.getInt("rating_star"),
                rs.getString("comment"), rs.getLong("create_time")), itemId, beforeId, beforeId, limit + 1);
    }

    /** Cho trang /ui: đánh giá mới nhất của mọi sản phẩm. */
    public List<Comment> latestComments(int limit) {
        return jdbc.query("""
                SELECT comment_id, item_id, model_id, order_sn, buyer_username, rating_star, comment, create_time
                FROM tbl_shopee_comment ORDER BY comment_id DESC LIMIT ?
                """, (rs, row) -> new Comment(rs.getLong("comment_id"), rs.getLong("item_id"), rs.getLong("model_id"),
                rs.getString("order_sn"), rs.getString("buyer_username"), rs.getInt("rating_star"),
                rs.getString("comment"), rs.getLong("create_time")), limit);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * @param fromBuyer true khi khách gửi vào: tăng unread. Shop gửi ra thì unread về 0.
     *                  buyerName rỗng không ghi đè tên đã có.
     */
    public StoredMessage appendMessage(long shopId, long buyerId, String buyerName, boolean fromBuyer,
                                       long fromId, String fromUserName, long toId, String toUserName,
                                       String messageType, String contentJson, String status, long createdTimestamp) {
        String name = buyerName == null ? "" : buyerName;
        return transactions.execute(tx -> {
            Long conversationId = jdbc.queryForObject("""
                    INSERT INTO tbl_shopee_conversation (shop_id, to_id, to_name, unread_count, last_message_timestamp)
                    VALUES (?, ?, ?, 0, ?)
                    ON CONFLICT (shop_id, to_id) DO UPDATE SET
                        to_name = CASE
                            WHEN EXCLUDED.to_name <> '' THEN EXCLUDED.to_name
                            ELSE tbl_shopee_conversation.to_name
                        END
                    RETURNING conversation_id
                    """, Long.class, shopId, buyerId, name, createdTimestamp);
            Long messageId = jdbc.queryForObject("""
                    INSERT INTO tbl_shopee_message
                        (conversation_id, shop_id, from_id, from_user_name, to_id, to_user_name,
                         message_type, content, created_timestamp, status, business_type)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                    RETURNING message_id
                    """, Long.class, conversationId, shopId, fromId, fromUserName, toId, toUserName,
                    messageType, contentJson, createdTimestamp, status);
            jdbc.update("""
                    UPDATE tbl_shopee_conversation SET
                        unread_count = CASE WHEN ? THEN unread_count + 1 ELSE 0 END,
                        latest_message_id = ?,
                        latest_message_type = ?,
                        latest_message_content = ?,
                        latest_message_from_id = ?,
                        last_message_timestamp = ?
                    WHERE conversation_id = ?
                    """, fromBuyer, Long.toString(messageId), messageType, contentJson, fromId,
                    createdTimestamp, conversationId);
            return new StoredMessage(Long.toString(messageId), Long.toString(conversationId), fromId, fromUserName,
                    toId, toUserName, messageType, contentJson, createdTimestamp, status);
        });
    }

    public void saveWebchatPush(String messageId, long shopId, String callbackUrl, String rawBody, String authorization,
                                long timestamp) {
        jdbc.update("""
                INSERT INTO tbl_shopee_webchat_push
                    (message_id, shop_id, code, callback_url, raw_body, "authorization", "timestamp")
                VALUES (?, ?, 10, ?, ?, ?, ?)
                """, Long.parseLong(messageId), shopId, callbackUrl, rawBody, authorization, timestamp);
    }

    public String buyerName(long shopId, long buyerId) {
        List<String> names = jdbc.query(
                "SELECT to_name FROM tbl_shopee_conversation WHERE shop_id = ? AND to_id = ?",
                (rs, row) -> rs.getString("to_name"), shopId, buyerId);
        return names.isEmpty() ? "" : names.getFirst();
    }

    public boolean conversationExists(String conversationId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tbl_shopee_conversation WHERE conversation_id = ?",
                Integer.class, conversationKey(conversationId));
        return count != null && count > 0;
    }

    public List<StoredMessage> messages(String conversationId, int limit, int offset) {
        return jdbc.query("""
                SELECT message_id, conversation_id, from_id, from_user_name, to_id, to_user_name,
                       message_type, content, created_timestamp, status
                FROM tbl_shopee_message
                WHERE conversation_id = ?
                ORDER BY created_timestamp, message_id
                LIMIT ? OFFSET ?
                """, (rs, row) -> messageRow(rs), conversationKey(conversationId), limit, offset);
    }

    /** Tin đầu tiên shop gửi trong hội thoại sau tin {@code afterMessageId} (T-21.6: bench chờ câu trả lời). */
    public Optional<StoredMessage> shopReplyAfter(String conversationId, String afterMessageId, long shopId) {
        return jdbc.query("""
                SELECT message_id, conversation_id, from_id, from_user_name, to_id, to_user_name,
                       message_type, content, created_timestamp, status
                FROM tbl_shopee_message
                WHERE conversation_id = ? AND message_id > ? AND from_id = ?
                ORDER BY message_id
                LIMIT 1
                """, (rs, row) -> messageRow(rs), conversationKey(conversationId), Long.parseLong(afterMessageId),
                shopId).stream().findFirst();
    }

    public int messageCount(String conversationId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tbl_shopee_message WHERE conversation_id = ?",
                Integer.class, conversationKey(conversationId));
        return count == null ? 0 : count;
    }

    public List<StoredConversation> conversations(long shopId, int limit) {
        return jdbc.query("""
                SELECT conversation_id, to_id, to_name, unread_count, latest_message_id, latest_message_type,
                       latest_message_content, latest_message_from_id, last_message_timestamp
                FROM tbl_shopee_conversation
                WHERE shop_id = ?
                ORDER BY last_message_timestamp DESC
                LIMIT ?
                """, (rs, row) -> new StoredConversation(Long.toString(rs.getLong("conversation_id")),
                rs.getLong("to_id"), rs.getString("to_name"), rs.getInt("unread_count"),
                rs.getString("latest_message_id"), rs.getString("latest_message_type"),
                rs.getString("latest_message_content"), rs.getLong("latest_message_from_id"),
                rs.getLong("last_message_timestamp")), shopId, limit);
    }

    /** Item hub đã đẩy giá/tồn hoặc có trong đơn, mới cập nhật trước. */
    public List<ItemView> items() {
        return jdbc.query("""
                SELECT i.item_id, i.item_sku, i.item_name, i.item_status, i.create_time, i.update_time,
                       p.original_price,
                       (SELECT SUM(s.stock) FROM tbl_shopee_seller_stock s
                         WHERE s.item_id = i.item_id AND s.model_id = 0) AS stock,
                       (SELECT COUNT(DISTINCT m.model_id) FROM (
                            SELECT model_id FROM tbl_shopee_price_list WHERE item_id = i.item_id
                            UNION SELECT model_id FROM tbl_shopee_seller_stock WHERE item_id = i.item_id) m) AS models
                FROM tbl_shopee_item i
                LEFT JOIN tbl_shopee_price_list p ON p.item_id = i.item_id AND p.model_id = 0
                ORDER BY i.update_time DESC, i.item_id DESC
                """, (rs, row) -> new ItemView(rs.getLong("item_id"), rs.getString("item_sku"),
                rs.getString("item_name"), rs.getString("item_status"),
                rs.getObject("original_price") == null ? null : rs.getLong("original_price"),
                rs.getObject("stock") == null ? null : rs.getLong("stock"),
                rs.getInt("models"), rs.getLong("create_time"), rs.getLong("update_time")));
    }

    /** Đơn mới nhất trước, tối đa {@code limit}. */
    public List<OrderView> orders(int limit) {
        return jdbc.query("""
                SELECT o.order_sn, o.order_status, o.total_amount, o.cod, o.message_to_seller, o.create_time,
                       o.update_time, l.item_id, l.item_sku, l.item_name, l.model_quantity_purchased,
                       l.model_original_price, l.model_name, l.model_sku
                FROM tbl_shopee_order o
                LEFT JOIN LATERAL (
                    SELECT * FROM tbl_shopee_order_item it WHERE it.order_sn = o.order_sn ORDER BY it.id LIMIT 1
                ) l ON true
                ORDER BY o.create_time DESC, o.order_sn DESC
                LIMIT ?
                """, (rs, row) -> new OrderView(rs.getString("order_sn"), rs.getString("order_status"),
                rs.getLong("total_amount"), rs.getBoolean("cod"), rs.getString("message_to_seller"),
                rs.getLong("create_time"), rs.getLong("update_time"),
                rs.getObject("item_id") == null ? null : new OrderLine(rs.getLong("item_id"), rs.getString("item_sku"),
                        rs.getString("item_name"), rs.getInt("model_quantity_purchased"),
                        rs.getLong("model_original_price"), rs.getString("model_name"), rs.getString("model_sku"))),
                limit);
    }

    public Stats stats() {
        return jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM tbl_shopee_item) AS items,
                       (SELECT COUNT(*) FROM tbl_shopee_order) AS orders,
                       (SELECT COUNT(*) FROM tbl_shopee_conversation) AS conversations,
                       (SELECT COUNT(*) FROM tbl_shopee_message) AS messages
                """, (rs, row) -> new Stats(rs.getInt("items"), rs.getInt("orders"), rs.getInt("conversations"),
                rs.getInt("messages")));
    }

    public void saveImage(long shopId, String imageId, String contentType, byte[] data) {
        jdbc.update("INSERT INTO tbl_shopee_image (image_id, shop_id, content_type, data, create_time) VALUES (?, ?, ?, ?, ?)",
                imageId, shopId, contentType, data, Instant.now().getEpochSecond());
    }

    public Optional<Image> image(String imageId) {
        return jdbc.query("SELECT image_id, content_type, data FROM tbl_shopee_image WHERE image_id = ?",
                (rs, row) -> new Image(rs.getString("image_id"), rs.getString("content_type"), rs.getBytes("data")),
                imageId).stream().findFirst();
    }

    /** Ảnh nào trong danh sách chưa upload (hoặc của shop khác). */
    public List<String> missingImages(long shopId, List<String> imageIds) {
        List<String> found = jdbc.queryForList("SELECT image_id FROM tbl_shopee_image WHERE shop_id = ? AND image_id = ANY (?)",
                String.class, shopId, imageIds.toArray(String[]::new));
        return imageIds.stream().filter(id -> !found.contains(id)).toList();
    }

    /**
     * add_item: cấp item_id mới, ghi nội dung + giá + tồn model 0 (kho mặc định) trong 1 transaction. Item vào
     * {@code REVIEWING} (lần duyệt 1, T-54.1); {@code listedStatus} là trạng thái shop muốn sau khi duyệt đạt.
     */
    public long createItem(long shopId, ItemContent content, String listedStatus, long originalPrice, long stock) {
        long now = Instant.now().getEpochSecond();
        Long id = transactions.execute(status -> {
            long itemId = jdbc.queryForObject("SELECT nextval('tbl_shopee_item_id_seq')", Long.class);
            jdbc.update("""
                    INSERT INTO tbl_shopee_item (item_id, shop_id, item_sku, item_name, item_status, listed_status,
                        review_version, description, category_id, brand_name, weight, image_id_list, create_time,
                        update_time)
                    VALUES (?, ?, ?, ?, 'REVIEWING', ?, 1, ?, ?, ?, ?, ?, ?, ?)
                    """, itemId, shopId, content.itemSku(), content.itemName(), listedStatus, content.description(),
                    content.categoryId(), content.brandName(), content.weight(), String.join(",", content.imageIds()),
                    now, now);
            jdbc.update("INSERT INTO tbl_shopee_price_list (item_id, model_id, original_price) VALUES (?, 0, ?)",
                    itemId, originalPrice);
            jdbc.update("INSERT INTO tbl_shopee_seller_stock (item_id, model_id, location_id, stock) VALUES (?, 0, '-', ?)",
                    itemId, stock);
            return itemId;
        });
        return id == null ? 0 : id;
    }

    /**
     * update_item: chỉ ghi field khác null, item vào {@code REVIEWING} với lần duyệt mới (T-54.1), xoá lý do cũ.
     * @return số lần duyệt mới, rỗng nếu item không có.
     */
    public Optional<Integer> updateItem(long shopId, long itemId, ItemContent content) {
        long now = Instant.now().getEpochSecond();
        return jdbc.queryForList("""
                UPDATE tbl_shopee_item SET
                    item_sku = COALESCE(?, item_sku),
                    item_name = COALESCE(?, item_name),
                    description = COALESCE(?, description),
                    category_id = COALESCE(?, category_id),
                    brand_name = COALESCE(?, brand_name),
                    weight = COALESCE(?, weight),
                    image_id_list = COALESCE(?, image_id_list),
                    item_status = 'REVIEWING',
                    item_status_details = '[]',
                    review_version = review_version + 1,
                    update_time = ?
                WHERE item_id = ? AND shop_id = ?
                RETURNING review_version
                """, Integer.class, content.itemSku(), content.itemName(), content.description(), content.categoryId(),
                content.brandName(), content.weight(),
                content.imageIds() == null ? null : String.join(",", content.imageIds()), now,
                itemId, shopId).stream().findFirst();
    }

    /**
     * unlist_item: ghi trạng thái shop muốn; item đang bán / đang ẩn thì đổi ngay, đang duyệt thì áp dụng khi duyệt đạt.
     */
    public boolean setListedStatus(long shopId, long itemId, String listedStatus) {
        return jdbc.update("""
                UPDATE tbl_shopee_item SET listed_status = ?,
                    item_status = CASE WHEN item_status IN ('NORMAL', 'UNLIST') THEN ? ELSE item_status END,
                    update_time = ?
                WHERE item_id = ? AND shop_id = ?
                """, listedStatus, listedStatus, Instant.now().getEpochSecond(), itemId, shopId) == 1;
    }

    /**
     * Ghi kết luận duyệt nếu còn đúng lần duyệt {@code version} (sửa đè thì kết luận cũ bị bỏ). Đạt
     * ({@code approved}) thì item về {@code listed_status}, không thì {@code BANNED} kèm lý do.
     */
    public Optional<ReviewResult> concludeReview(long itemId, int version, boolean approved, String detailsJson) {
        return jdbc.query("""
                UPDATE tbl_shopee_item SET
                    item_status = CASE WHEN ? THEN listed_status ELSE 'BANNED' END,
                    item_status_details = ?,
                    update_time = ?
                WHERE item_id = ? AND review_version = ? AND item_status = 'REVIEWING'
                RETURNING item_id, item_status, item_status_details, update_time
                """, (rs, row) -> new ReviewResult(rs.getLong("item_id"), rs.getString("item_status"),
                rs.getString("item_status_details"), rs.getLong("update_time")),
                approved, detailsJson, Instant.now().getEpochSecond(), itemId, version).stream().findFirst();
    }

    /** Ép kết quả duyệt (control API): tăng lần duyệt để huỷ kết luận đang chờ. */
    public Optional<ReviewResult> forceReview(long shopId, long itemId, String itemStatus, String detailsJson) {
        return jdbc.query("""
                UPDATE tbl_shopee_item SET
                    item_status = CASE WHEN ? = 'NORMAL' THEN listed_status ELSE ? END,
                    item_status_details = ?,
                    review_version = review_version + 1,
                    update_time = ?
                WHERE item_id = ? AND shop_id = ?
                RETURNING item_id, item_status, item_status_details, update_time
                """, (rs, row) -> new ReviewResult(rs.getLong("item_id"), rs.getString("item_status"),
                rs.getString("item_status_details"), rs.getLong("update_time")),
                itemStatus, itemStatus, detailsJson, Instant.now().getEpochSecond(), itemId, shopId).stream().findFirst();
    }

    public void saveViolationPush(long itemId, String itemStatus, String rawBody, String authorization) {
        jdbc.update("""
                INSERT INTO tbl_shopee_violation_push (item_id, item_status, raw_body, "authorization", create_time)
                VALUES (?, ?, ?, ?, ?)
                """, itemId, itemStatus, rawBody, authorization, Instant.now().getEpochSecond());
    }

    /** unlist_item và (T-54.1) kết quả duyệt. @return false nếu item không có. */
    public boolean setItemStatus(long shopId, long itemId, String itemStatus) {
        return jdbc.update("UPDATE tbl_shopee_item SET item_status = ?, update_time = ? WHERE item_id = ? AND shop_id = ?",
                itemStatus, Instant.now().getEpochSecond(), itemId, shopId) == 1;
    }

    public Optional<ItemDetail> itemDetail(long shopId, long itemId) {
        return jdbc.query("""
                SELECT i.*, p.original_price, s.stock
                FROM tbl_shopee_item i
                LEFT JOIN tbl_shopee_price_list p ON p.item_id = i.item_id AND p.model_id = 0
                LEFT JOIN tbl_shopee_seller_stock s
                    ON s.item_id = i.item_id AND s.model_id = 0 AND s.location_id = '-'
                WHERE i.item_id = ? AND i.shop_id = ?
                """, (rs, row) -> new ItemDetail(rs.getLong("item_id"), rs.getString("item_sku"),
                rs.getString("item_name"), rs.getString("item_status"), rs.getString("description"),
                rs.getObject("category_id") == null ? null : rs.getLong("category_id"), rs.getString("brand_name"),
                rs.getBigDecimal("weight"),
                rs.getString("image_id_list").isEmpty() ? List.of() : List.of(rs.getString("image_id_list").split(",")),
                rs.getObject("original_price") == null ? null : rs.getLong("original_price"),
                rs.getObject("stock") == null ? null : rs.getLong("stock"),
                rs.getLong("create_time"), rs.getLong("update_time"), rs.getString("listed_status"),
                rs.getInt("review_version"), rs.getString("item_status_details")), itemId, shopId).stream().findFirst();
    }

    // ---------- Khuyến mãi (T-52.2) ----------

    /** Voucher của shop. {@code status(now)}: upcoming / ongoing / expired (ended = kết thúc sớm). */
    public record Voucher(long voucherId, String voucherName, String voucherCode, int voucherType, int rewardType,
                          long discountAmount, long minBasketPrice, int usageQuantity, long startTime, long endTime,
                          boolean ended) {
        public String status(long now) {
            return ended || now >= endTime ? "expired" : now >= startTime ? "ongoing" : "upcoming";
        }
    }

    public record Discount(long discountId, String discountName, long startTime, long endTime, boolean ended) {
        public String status(long now) {
            return ended || now >= endTime ? "expired" : now >= startTime ? "ongoing" : "upcoming";
        }
    }

    public record DiscountItem(long itemId, String itemName, Long originalPrice, long promotionPrice, int purchaseLimit) {
    }

    public long createVoucher(long shopId, Voucher v) {
        long now = Instant.now().getEpochSecond();
        return jdbc.queryForObject("""
                INSERT INTO tbl_shopee_voucher (shop_id, voucher_name, voucher_code, voucher_type, reward_type,
                    discount_amount, min_basket_price, usage_quantity, start_time, end_time, create_time, update_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING voucher_id
                """, Long.class, shopId, v.voucherName(), v.voucherCode(), v.voucherType(), v.rewardType(),
                v.discountAmount(), v.minBasketPrice(), v.usageQuantity(), v.startTime(), v.endTime(), now, now);
    }

    public void saveVoucher(long shopId, Voucher v) {
        jdbc.update("""
                UPDATE tbl_shopee_voucher SET voucher_name = ?, voucher_code = ?, discount_amount = ?,
                    min_basket_price = ?, usage_quantity = ?, start_time = ?, end_time = ?, ended = ?, update_time = ?
                WHERE voucher_id = ? AND shop_id = ?
                """, v.voucherName(), v.voucherCode(), v.discountAmount(), v.minBasketPrice(), v.usageQuantity(),
                v.startTime(), v.endTime(), v.ended(), Instant.now().getEpochSecond(), v.voucherId(), shopId);
    }

    public void deleteVoucher(long shopId, long voucherId) {
        jdbc.update("UPDATE tbl_shopee_voucher SET deleted = true, update_time = ? WHERE voucher_id = ? AND shop_id = ?",
                Instant.now().getEpochSecond(), voucherId, shopId);
    }

    public Optional<Voucher> voucher(long shopId, long voucherId) {
        return jdbc.query("SELECT * FROM tbl_shopee_voucher WHERE voucher_id = ? AND shop_id = ? AND NOT deleted",
                (rs, row) -> voucherRow(rs), voucherId, shopId).stream().findFirst();
    }

    /** Mã đang dùng (chưa xoá, chưa hết hạn) bởi voucher khác. */
    public boolean voucherCodeTaken(long shopId, String code, long exceptId, long now) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM tbl_shopee_voucher
                WHERE shop_id = ? AND voucher_code = ? AND voucher_id <> ? AND NOT deleted AND NOT ended AND end_time > ?
                """, Integer.class, shopId, code, exceptId, now);
        return n != null && n > 0;
    }

    public List<Voucher> vouchers(long shopId) {
        return jdbc.query("SELECT * FROM tbl_shopee_voucher WHERE shop_id = ? AND NOT deleted ORDER BY voucher_id DESC",
                (rs, row) -> voucherRow(rs), shopId);
    }

    private static Voucher voucherRow(ResultSet rs) throws SQLException {
        return new Voucher(rs.getLong("voucher_id"), rs.getString("voucher_name"), rs.getString("voucher_code"),
                rs.getInt("voucher_type"), rs.getInt("reward_type"), rs.getLong("discount_amount"),
                rs.getLong("min_basket_price"), rs.getInt("usage_quantity"), rs.getLong("start_time"),
                rs.getLong("end_time"), rs.getBoolean("ended"));
    }

    public long createDiscount(long shopId, String name, long startTime, long endTime) {
        long now = Instant.now().getEpochSecond();
        return jdbc.queryForObject("""
                INSERT INTO tbl_shopee_discount (shop_id, discount_name, start_time, end_time, create_time, update_time)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING discount_id
                """, Long.class, shopId, name, startTime, endTime, now, now);
    }

    public void saveDiscount(long shopId, Discount d) {
        jdbc.update("""
                UPDATE tbl_shopee_discount SET discount_name = ?, start_time = ?, end_time = ?, ended = ?, update_time = ?
                WHERE discount_id = ? AND shop_id = ?
                """, d.discountName(), d.startTime(), d.endTime(), d.ended(), Instant.now().getEpochSecond(),
                d.discountId(), shopId);
    }

    public void deleteDiscount(long shopId, long discountId) {
        jdbc.update("UPDATE tbl_shopee_discount SET deleted = true, update_time = ? WHERE discount_id = ? AND shop_id = ?",
                Instant.now().getEpochSecond(), discountId, shopId);
    }

    public Optional<Discount> discount(long shopId, long discountId) {
        return jdbc.query("SELECT * FROM tbl_shopee_discount WHERE discount_id = ? AND shop_id = ? AND NOT deleted",
                (rs, row) -> discountRow(rs), discountId, shopId).stream().findFirst();
    }

    public List<Discount> discounts(long shopId) {
        return jdbc.query("SELECT * FROM tbl_shopee_discount WHERE shop_id = ? AND NOT deleted ORDER BY discount_id DESC",
                (rs, row) -> discountRow(rs), shopId);
    }

    private static Discount discountRow(ResultSet rs) throws SQLException {
        return new Discount(rs.getLong("discount_id"), rs.getString("discount_name"), rs.getLong("start_time"),
                rs.getLong("end_time"), rs.getBoolean("ended"));
    }

    /** Ghi (thêm hoặc sửa) 1 item của discount. */
    public void saveDiscountItem(long discountId, long itemId, long promotionPrice, int purchaseLimit) {
        jdbc.update("""
                INSERT INTO tbl_shopee_discount_item (discount_id, item_id, item_promotion_price, purchase_limit)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (discount_id, item_id) DO UPDATE SET item_promotion_price = EXCLUDED.item_promotion_price,
                    purchase_limit = EXCLUDED.purchase_limit
                """, discountId, itemId, promotionPrice, purchaseLimit);
    }

    public boolean deleteDiscountItem(long discountId, long itemId) {
        return jdbc.update("DELETE FROM tbl_shopee_discount_item WHERE discount_id = ? AND item_id = ?",
                discountId, itemId) == 1;
    }

    public List<DiscountItem> discountItems(long discountId) {
        return jdbc.query("""
                SELECT d.item_id, i.item_name, p.original_price, d.item_promotion_price, d.purchase_limit
                FROM tbl_shopee_discount_item d
                LEFT JOIN tbl_shopee_item i ON i.item_id = d.item_id
                LEFT JOIN tbl_shopee_price_list p ON p.item_id = d.item_id AND p.model_id = 0
                WHERE d.discount_id = ? ORDER BY d.item_id
                """, (rs, row) -> new DiscountItem(rs.getLong("item_id"), rs.getString("item_name"),
                rs.getObject("original_price") == null ? null : rs.getLong("original_price"),
                rs.getLong("item_promotion_price"), rs.getInt("purchase_limit")), discountId);
    }

    /** Discount khác (chưa xoá, chưa kết thúc, giao thời gian) đang chứa item: Shopee không cho 1 item ở 2 discount. */
    public Optional<Long> overlappingDiscount(long itemId, long exceptDiscountId, long startTime, long endTime, long now) {
        return jdbc.queryForList("""
                SELECT d.discount_id FROM tbl_shopee_discount_item di JOIN tbl_shopee_discount d USING (discount_id)
                WHERE di.item_id = ? AND d.discount_id <> ? AND NOT d.deleted AND NOT d.ended AND d.end_time > ?
                  AND d.start_time < ? AND d.end_time > ?
                """, Long.class, itemId, exceptDiscountId, now, endTime, startTime).stream().findFirst();
    }

    /** Xóa toàn bộ dữ liệu simulator (POST /sim/reset). Giữ lịch sử Flyway. */
    public void reset() {
        jdbc.execute("TRUNCATE TABLE " + ALL_TABLES + " RESTART IDENTITY CASCADE");
        jdbc.execute("ALTER SEQUENCE tbl_shopee_item_id_seq RESTART");
    }

    /** Cho test đọc thẳng bảng. */
    public JdbcTemplate jdbc() {
        return jdbc;
    }

    private static StoredMessage messageRow(ResultSet rs) throws SQLException {
        return new StoredMessage(Long.toString(rs.getLong("message_id")),
                Long.toString(rs.getLong("conversation_id")), rs.getLong("from_id"), rs.getString("from_user_name"),
                rs.getLong("to_id"), rs.getString("to_user_name"), rs.getString("message_type"),
                rs.getString("content"), rs.getLong("created_timestamp"), rs.getString("status"));
    }

    private static long conversationKey(String conversationId) {
        try {
            return Long.parseLong(conversationId);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("Wrong parameters, detail: conversation_id.");
        }
    }

    @PreDestroy
    public void close() {
        if (pool != null) {
            pool.close();
        }
    }

    private void upsertItem(long shopId, long itemId, String itemSku, String itemName, long now) {
        jdbc.update("""
                INSERT INTO tbl_shopee_item (item_id, shop_id, item_sku, item_name, item_status, create_time, update_time)
                VALUES (?, ?, ?, ?, 'NORMAL', ?, ?)
                ON CONFLICT (item_id) DO UPDATE SET
                    shop_id = EXCLUDED.shop_id,
                    item_sku = COALESCE(EXCLUDED.item_sku, tbl_shopee_item.item_sku),
                    item_name = COALESCE(EXCLUDED.item_name, tbl_shopee_item.item_name),
                    update_time = EXCLUDED.update_time
                """, itemId, shopId, itemSku, itemName, now, now);
    }

    private static void ensureDatabase(SimProperties.Datasource database) {
        String url = database.url();
        String name = databaseName(url);
        if ("postgres".equals(name)) {
            return;
        }
        if (!"shopee".equals(name)) {
            throw new IllegalStateException("Database simulator Shopee phải tên là shopee hoặc postgres");
        }
        String adminUrl = adminUrl(url);
        try (Connection connection = DriverManager.getConnection(adminUrl, database.username(), database.password());
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            try (ResultSet found = statement.executeQuery("SELECT 1 FROM pg_database WHERE datname = 'shopee'")) {
                if (found.next()) {
                    return;
                }
            }
            statement.execute("CREATE DATABASE shopee");
        } catch (SQLException error) {
            throw new IllegalStateException("Không tạo được database shopee tại " + adminUrl, error);
        }
    }

    static String databaseName(String url) {
        int scheme = url.indexOf("://");
        int slash = scheme < 0 ? -1 : url.indexOf('/', scheme + 3);
        if (slash < 0 || slash == url.length() - 1) {
            throw new IllegalArgumentException("SHOPEE_DB_URL thiếu tên database");
        }
        int query = url.indexOf('?', slash);
        return query < 0 ? url.substring(slash + 1) : url.substring(slash + 1, query);
    }

    static String adminUrl(String url) {
        int scheme = url.indexOf("://");
        int slash = url.indexOf('/', scheme + 3);
        int query = url.indexOf('?', slash);
        String suffix = query < 0 ? "" : url.substring(query);
        return url.substring(0, slash + 1) + "postgres" + suffix;
    }
}
