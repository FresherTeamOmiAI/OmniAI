package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokModels.Conversation;
import com.omniai.channel.tiktok.TiktokModels.Message;

import java.util.List;

/**
 * Hub gửi dữ liệu ra TikTok Shop (Customer Service, Event). Bản duy nhất là {@link HttpTiktokShopClient}, gọi theo schema
 * thật tới {@code omniai.tiktok.base-url} (S2: simulator, decisions #22). Interface để test mock và để thêm Products,
 * Orders, Promotion ở US-50..53.
 */
public interface TiktokShopClient {

    /** Send Message (202606), type TEXT, sender_role ROBOT (câu bot). Trả message_id. */
    String sendText(String shopId, String conversationId, String text);

    /** Send Message (202606), type TEXT, sender_role CUSTOMER_SERVICE: câu nhân viên gõ (US-35, T-58.4). Trả message_id. */
    String sendAgentText(String shopId, String conversationId, String text);

    /**
     * Send Message type ORDER_CARD ({@code {"order_id": ...}}), sender_role ROBOT: thẻ đơn sau câu tóm tắt khi bot vừa
     * lên đơn thay khách (T-59.4, decisions #111). Trả message_id.
     */
    default String sendOrderCard(String shopId, String conversationId, String orderId) {
        throw new UnsupportedOperationException("sendOrderCard");
    }

    /** Get Conversation Messages, đi hết các trang, sắp tăng dần theo index. */
    List<Message> listMessages(String shopId, String conversationId);

    /** Get Conversations, đi hết các trang. */
    List<Conversation> listConversations(String shopId);

    /** Mark Buyer Messages as Read. */
    void markRead(String shopId, String conversationId);

    /** Update Shop Webhook cho từng event_type. */
    void registerWebhooks(String shopId, String address, List<String> eventTypes);

    // ---------- Products (US-50) ----------

    /** Upload Product Image (multipart, use_case MAIN_IMAGE). Trả uri để dùng trong main_images. */
    String uploadProductImage(String shopId, byte[] data, String fileName);

    /** Create Product (202309). */
    TiktokModels.ProductResult createProduct(String shopId, TiktokModels.ProductBody body);

    /** Edit Product (202509): thay toàn bộ nội dung. */
    TiktokModels.ProductResult editProduct(String shopId, String productId, TiktokModels.ProductBody body);

    /** Activate (true) / Deactivate (false) Products. */
    void setProductActive(String shopId, String productId, boolean active);

    /** Update Price (202309), VND. */
    void updatePrice(String shopId, String productId, String skuId, long amount);

    /** Update Inventory (202309), 1 kho. */
    void updateInventory(String shopId, String productId, String skuId, String warehouseId, int quantity);

    // ---------- Promotion (US-52) ----------

    default TiktokModels.ActivityResult createActivity(String shopId, TiktokModels.ActivityBody body) {
        throw new UnsupportedOperationException("createActivity");
    }

    default TiktokModels.ActivityResult updateActivity(String shopId, String activityId, TiktokModels.ActivityBody body) {
        throw new UnsupportedOperationException("updateActivity");
    }

    default TiktokModels.Activity getActivity(String shopId, String activityId) {
        throw new UnsupportedOperationException("getActivity");
    }

    default void updateActivityProducts(String shopId, String activityId, TiktokModels.ActivityProductsBody body) {
        throw new UnsupportedOperationException("updateActivityProducts");
    }

    default void removeActivityProducts(String shopId, String activityId, TiktokModels.RemoveActivityProductsBody body) {
        throw new UnsupportedOperationException("removeActivityProducts");
    }

    default void deactivateActivity(String shopId, String activityId) {
        throw new UnsupportedOperationException("deactivateActivity");
    }

    /** Get Product (202309), để đọc trạng thái duyệt và lý do từ chối (US-54). */
    default TiktokModels.ProductDetail getProduct(String shopId, String productId) {
        throw new UnsupportedOperationException("getProduct");
    }

    /**
     * Đánh giá của 1 sản phẩm, mới trước (US-55). <b>Không phải API TikTok</b>: TikTok không cho seller đọc đánh giá,
     * đây là API riêng của simulator (T-55.2). {@code pageToken} null cho trang đầu.
     */
    default TiktokModels.ReviewList listReviews(String shopId, String productId, String pageToken, int pageSize) {
        throw new UnsupportedOperationException("listReviews");
    }

    // ---------- Orders (US-51) ----------

    /** Ship Package (Fulfillment 202309): shop xác nhận giao package, bên vận chuyển đến lấy (PICKUP). */
    default void shipPackage(String shopId, String packageId) {
        throw new UnsupportedOperationException("shipPackage");
    }

    /** Cancel Order (Return &amp; Refund 202309, chưa đối chiếu docv2): seller huỷ đơn. */
    default TiktokModels.CancelOrderResult cancelOrder(String shopId, String orderId, String cancelReason) {
        throw new UnsupportedOperationException("cancelOrder");
    }

    /** Get Order Detail (202507), tối đa 50 id. Id không có thì sàn bỏ qua. */
    default List<TiktokModels.Order> getOrders(String shopId, List<String> orderIds) {
        throw new UnsupportedOperationException("getOrders");
    }
}
