package com.omniai.channel.tiktok;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * DTO của TikTok Shop dùng ở hub (JSON snake_case, khác phần còn lại của backend nên có JsonMapper riêng, không phải bean).
 * Trường lấy theo docv2: docs/channel-api/tiktok-dto.md. Fixture: shared/channel-fixtures/tiktok/.
 */
public final class TiktokModels {

    /**
     * JsonMapper snake_case chỉ dùng cho hợp đồng TikTok. Trường lạ thì bỏ qua, trường số thiếu thì về 0:
     * sàn thêm hoặc bớt trường không được làm hub lỗi.
     */
    public static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private TiktokModels() {
    }

    // ---------- Authorization ----------

    /** Get/Refresh Access Token (chưa đối chiếu). *_expire_in là thời điểm hết hạn, Unix giây. */
    public record TokenData(String accessToken, long accessTokenExpireIn, String refreshToken, long refreshTokenExpireIn,
                            String openId, String sellerName, String sellerBaseRegion, int userType,
                            List<String> grantedScopes) {
    }

    public record AuthorizedShop(String id, String name, String region, String sellerType, String cipher, String code) {
    }

    public record AuthorizedShops(List<AuthorizedShop> shops) {
    }

    // ---------- Event ----------

    public record UpdateWebhookRequest(String address, String eventType) {
    }

    // ---------- Customer Service ----------

    public record Sender(String imUserId, String role, String nickname, String avatar) {
    }

    public record Message(String id, String type, String content, long createTime, boolean isVisible,
                          Sender sender, String index) {
    }

    public record MessagesPage(String nextPageToken, List<Message> messages) {
    }

    public record Participant(String imUserId, String userId, String role, String nickname, String avatar) {
    }

    public record Conversation(String id, int participantCount, boolean canSendMessage, int unreadCount,
                               long createTime, List<Participant> participants, Message latestMessage) {
    }

    public record ConversationsPage(String nextPageToken, List<Conversation> conversations) {
    }

    /** sender_role: CUSTOMER_SERVICE | SYSTEM | ROBOT. Bot của hub gửi ROBOT. */
    // ---------- Products (docv2, US-50; docs/channel-api/tiktok-dto.md mục Products) ----------

    public record ProductImage(String uri) {
    }

    public record ProductPrice(String amount, String currency) {
    }

    public record ProductInventory(String warehouseId, Integer quantity) {
    }

    public record ProductSku(String id, String sellerSku, ProductPrice price, List<ProductInventory> inventory) {
    }

    public record ProductWeight(String value, String unit) {
    }

    /** Body Create Product (202309) / Edit Product (202509). idempotencyKey chỉ dùng khi tạo. */
    public record ProductBody(String title, String description, String categoryId, List<ProductImage> mainImages,
                              List<ProductSku> skus, ProductWeight packageWeight, String saveMode,
                              String idempotencyKey) {
    }

    public record ProductSkuRef(String id, String sellerSku) {
    }

    public record ProductResult(String productId, List<ProductSkuRef> skus) {
    }

    public record SkuUpdateBody(List<ProductSku> skus) {
    }

    public record ProductIdsBody(List<String> productIds) {
    }

    public record UploadedImage(String uri, String url, int height, int width, String useCase) {
    }

    public record SendMessageRequest(String type, String content, String senderRole) {
    }

    public record SendMessageResponse(String messageId) {
    }

    // ---------- Orders (docv2 Get Order Detail 202507, US-51) ----------

    public record OrderPayment(String currency, String subTotal, String totalAmount) {
    }

    /** TikTok không có quantity: mỗi đơn vị hàng là 1 line item. */
    public record OrderLineItem(String id, String skuId, String productId, String productName, String sellerSku,
                                String salePrice, String originalPrice, String currency) {
    }

    /** {@code recipient_address}: SĐT đã che, vd. {@code (+84)9***-**456}. Không có khi đơn UNPAID / ON_HOLD. */
    public record RecipientAddress(String name, String phoneNumber, String fullAddress, String regionCode) {
    }

    /** {@code packages[].id}: Ship Package dùng id này (US-53). */
    public record OrderPackage(String id) {
    }

    public record Order(String id, String status, String userId, long createTime, long updateTime,
                        OrderPayment payment, List<OrderLineItem> lineItems, RecipientAddress recipientAddress,
                        List<OrderPackage> packages) {

        public Order(String id, String status, String userId, long createTime, long updateTime, OrderPayment payment,
                     List<OrderLineItem> lineItems) {
            this(id, status, userId, createTime, updateTime, payment, lineItems, null, List.of());
        }

        public Order(String id, String status, String userId, long createTime, long updateTime, OrderPayment payment,
                     List<OrderLineItem> lineItems, RecipientAddress recipientAddress) {
            this(id, status, userId, createTime, updateTime, payment, lineItems, recipientAddress, List.of());
        }
    }

    /** Body của Ship Package (docv2 Fulfillment 202309). */
    public record ShipPackageBody(String handoverMethod) {
    }

    /** Body của Cancel Order (Return &amp; Refund 202309, CHƯA ĐỐI CHIẾU docv2). */
    public record CancelOrderBody(String orderId, String cancelReason) {
    }

    public record CancelOrderResult(String cancelId, String cancelStatus) {
    }

    public record OrderList(List<Order> orders) {
    }

    /** data của webhook ORDER_STATUS_CHANGE (type 1). Hub chỉ dùng order_id rồi gọi Get Order Detail. */
    public record OrderStatusChangeEvent(String orderId, String orderStatus, boolean isOnHoldOrder, long updateTime) {
    }

    // ---------- Promotion (docv2 202309, US-52) ----------

    public record ActivityBody(String title, String activityType, String productLevel, String durationType,
                               Long beginTime, Long endTime) {
    }

    public record ActivityResult(String activityId, String title, String status, long createTime, long updateTime) {
    }

    public record ActivitySkuPrice(String id, String activityPriceAmount, Integer quantityLimit,
                                   Integer quantityPerUser) {
    }

    public record ActivityProduct(String id, Integer quantityLimit, Integer quantityPerUser,
                                  List<ActivitySkuPrice> skus) {
    }

    public record ActivityProductsBody(List<ActivityProduct> products) {
    }

    public record RemoveActivityProductsBody(List<String> productIds, List<String> skuIds) {
    }

    /** Get Activity (các trường hub dùng). */
    public record Activity(String activityId, String title, String status, long beginTime, long endTime) {
    }

    // ---------- Product audit (US-54) ----------

    /** Get Product (202309): chỉ các trường hub dùng cho trạng thái duyệt. {@code status} là trạng thái bán (ACTIVATE...). */
    public record ProductDetail(String id, String status, long updateTime, ProductAudit audit,
                                List<AuditFailedReason> auditFailedReasons) {
    }

    /** Trang đánh giá của API riêng simulator (US-55, T-55.2); {@code next_page_token} rỗng / null khi hết. */
    public record ReviewList(List<Review> reviews, String nextPageToken) {
    }

    /** 1 đánh giá; {@code create_time} là giây Unix, {@code rating} 1–5. Không phải schema TikTok (TikTok không có API này). */
    public record Review(String reviewId, String productId, String skuId, String orderId, int rating, String content,
                         String buyerNickname, long createTime) {
    }

    /** {@code audit.status}: NONE, AUDITING, FAILED, PRE_APPROVED, APPROVED. */
    public record ProductAudit(String status) {
    }

    public record AuditFailedReason(String listingPlatform, String position, List<String> reasons,
                                    List<String> suggestions) {
    }

    /** data của PRODUCT_AUDIT_STATUS_CHANGE (type 35, tên trường chưa đối chiếu). Hub chỉ cần product_id. */
    public record ProductAuditEvent(String productId, String status, long updateTime) {
    }

    // ---------- Webhook (chưa đối chiếu) ----------

    public record WebhookEnvelope(int type, String ttsNotificationId, String shopId, long timestamp, JsonNode data) {
    }

    /** data của NEW_MESSAGE. content là chuỗi JSON, với TEXT có dạng {"content": "..."}. */
    public record NewMessageEvent(String messageId, String conversationId, String type, String content,
                                  long createTime, boolean isVisible, String index, Sender sender) {
    }
}
