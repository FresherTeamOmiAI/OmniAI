package com.omniai.identity;

import com.omniai.common.ChannelType;

import java.util.Optional;

/**
 * Tra người mua và SĐT nhận hàng của 1 đơn qua Order API của sàn (US-26). Mỗi kênh có 1 bean (module channel cài).
 * Không có đơn thì trả rỗng; sàn lỗi / không gọi được thì ném {@link LinkErrors.OrderLookupUnavailable}.
 */
public interface OrderOwnerLookup {

    ChannelType channel();

    Optional<OrderOwner> find(String orderId);

    /**
     * @param buyerExternalId id người mua trên sàn (Shopee {@code buyer_user_id}, TikTok {@code user_id}); null nếu sàn
     *                        không trả
     * @param recipientPhone  SĐT nhận hàng như sàn trả (thường đã che, vd. {@code *******456}); null nếu không có
     */
    record OrderOwner(String buyerExternalId, String recipientPhone) {
    }
}
