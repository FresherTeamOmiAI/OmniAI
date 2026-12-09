package com.omniai.sim.tiktok.order;

import java.util.List;

/**
 * DTO nhóm Orders theo docv2 (Get Order List 202309, Get Order Detail 202507; docs/channel-api/tiktok-dto.md mục
 * Orders). Chỉ giữ các trường simulator dùng. Tiền là chuỗi số (VND không có phần lẻ), thời gian là Unix giây.
 * TikTok không có {@code quantity} ở line item: mỗi đơn vị hàng là một line item riêng (US-51).
 */
public final class OrderModels {

    private OrderModels() {
    }

    /** Trạng thái đơn theo docv2. */
    public static final List<String> STATUSES = List.of("UNPAID", "ON_HOLD", "AWAITING_SHIPMENT", "PARTIALLY_SHIPPING",
            "AWAITING_COLLECTION", "IN_TRANSIT", "DELIVERED", "COMPLETED", "CANCELLED");

    public record Payment(String currency, String subTotal, String shippingFee, String sellerDiscount,
                          String platformDiscount, String totalAmount, String originalTotalProductPrice) {
    }

    /** {@code recipient_address} không có khi đơn ở UNPAID / ON_HOLD (docv2). */
    public record RecipientAddress(String name, String phoneNumber, String fullAddress, String regionCode) {
    }

    public record LineItem(String id, String skuId, String productId, String productName, String skuName,
                           String sellerSku, String originalPrice, String salePrice, String currency,
                           String displayStatus) {
    }

    /** {@code packages[].id}: simulator tạo 1 package / đơn lúc đặt (T-53.2, Ship Package dùng id này). */
    public record OrderPackage(String id) {
    }

    public record Order(String id, String status, String userId, String buyerMessage, String buyerEmail,
                        long createTime, Long paidTime, long updateTime, Payment payment,
                        RecipientAddress recipientAddress, List<LineItem> lineItems, List<OrderPackage> packages,
                        Long rtsTime, String cancellationInitiator, String cancelReason, Long deliveryDueTime) {
    }

    /**
     * Phí và giảm giá khi đặt đơn qua {@code POST /sim/orders} (T-59.4). Sàn thật tự tính; simulator nhận từ bên gọi
     * (trang /ui, hoặc hub khi bot tạo đơn thay khách). {@code sellerDiscount} là tổng giảm của shop cho cả đơn
     * (flash sale + voucher). {@code voucherCode} chỉ simulator giữ, để trang đơn hiện tên voucher.
     */
    public record Pricing(long shippingFee, long sellerDiscount, String voucherCode, Long deliveryDueTime) {
        public static final Pricing NONE = new Pricing(0, 0, null, null);
    }

    /** {@code GET /sim/orders/{id}}: đơn + phần chỉ simulator có (mã voucher, link trang đơn trên /ui). */
    public record SimOrderView(Order order, String voucherCode, String orderUrl) {
    }

    /** Body của Ship Package (docv2 Fulfillment 202309), các trường simulator nhận. */
    public record ShipRequest(String handoverMethod) {
    }

    /** Body của Cancel Order (Return &amp; Refund 202309). CHƯA ĐỐI CHIẾU docv2 (docs/channel-api/tiktok.md mục 7.1). */
    public record CancelRequest(String orderId, String cancelReason) {
    }

    public record CancelResult(String cancelId, String cancelStatus) {
    }

    /** data của Get Order List. */
    public record OrderPage(List<Order> orders, String nextPageToken, int totalCount) {
    }

    /** data của Get Order Detail. */
    public record OrderList(List<Order> orders) {
    }

    /** Body của Get Order List (các trường lọc simulator hỗ trợ). */
    public record SearchRequest(String orderStatus, Long createTimeGe, Long createTimeLt, Long updateTimeGe,
                                Long updateTimeLt, String buyerUserId) {
    }

    /** data của webhook ORDER_STATUS_CHANGE (type 1). Trường theo trang Event docv2, chưa đối chiếu lại. */
    public record OrderStatusChange(String orderId, String orderStatus, boolean isOnHoldOrder, long updateTime) {
    }
}
