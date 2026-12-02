package com.omniai.channel.tiktok;

import com.omniai.common.ChannelType;
import com.omniai.identity.LinkErrors.OrderLookupUnavailable;
import com.omniai.identity.OrderOwnerLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Người mua + SĐT nhận hàng của đơn TikTok Shop cho liên kết bằng mã đơn (US-26): Get Order Detail trên shop đang ủy
 * quyền. {@code recipient_address} không có khi đơn chưa thanh toán (UNPAID / ON_HOLD) thì coi như không khớp.
 */
@Component
public class TiktokOrderOwnerLookup implements OrderOwnerLookup {

    private static final Logger log = LoggerFactory.getLogger(TiktokOrderOwnerLookup.class);

    private final TiktokShopClient client;
    private final TiktokTokenManager tokens;

    public TiktokOrderOwnerLookup(TiktokShopClient client, TiktokTokenManager tokens) {
        this.client = client;
        this.tokens = tokens;
    }

    @Override
    public ChannelType channel() {
        return ChannelType.TIKTOK;
    }

    @Override
    public Optional<OrderOwner> find(String orderId) {
        String shopId = tokens.activeShopId()
                .orElseThrow(() -> new OrderLookupUnavailable("Shop chưa kết nối TikTok Shop"));
        List<TiktokModels.Order> found;
        try {
            found = client.getOrders(shopId, List.of(orderId));
        } catch (RuntimeException e) {
            log.warn("Không gọi được TikTok Get Order Detail: {}", e.toString());
            throw new OrderLookupUnavailable("Chưa tra được đơn trên TikTok Shop, bạn thử lại sau nhé");
        }
        return found.stream().filter(o -> orderId.equals(o.id())).findFirst()
                .map(o -> new OrderOwner(o.userId(),
                        o.recipientAddress() == null ? null : o.recipientAddress().phoneNumber()));
    }
}
