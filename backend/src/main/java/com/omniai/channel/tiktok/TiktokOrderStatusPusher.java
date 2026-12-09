package com.omniai.channel.tiktok;

import com.omniai.channel.tiktok.TiktokTokenManager.NotAuthorizedException;
import com.omniai.order.OrderStatusPushFailed;
import com.omniai.order.OrderStatusPusher;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Đẩy quyết định của admin về đơn TikTok ra sàn (T-53.2, US-53), cài {@link OrderStatusPusher} của LucVT (T-53.1).
 * <ul>
 *   <li>Xác nhận = Ship Package cho package của đơn (Get Order Detail lấy {@code packages[0].id}), handover PICKUP.
 *       Trạng thái mới theo sàn: {@code AWAITING_COLLECTION}.</li>
 *   <li>Huỷ = Cancel Order với lý do seller; path, body và mã lý do theo tài liệu bên thứ ba, chưa đối chiếu docv2
 *       (docs/channel-api/tiktok.md mục 7.1).</li>
 * </ul>
 * Lỗi của sàn / mạng / chưa ủy quyền bọc thành {@link OrderStatusPushFailed}: admin thấy 502, hub không đổi gì. Owner: TuTM.
 */
@Component
public class TiktokOrderStatusPusher implements OrderStatusPusher {

    static final String CHANNEL = "TIKTOK";
    static final String AFTER_SHIP = "AWAITING_COLLECTION";

    /** Mã lý do của hub (AdminMarketplaceOrderService) → mã lý do seller huỷ của TikTok (giả định). */
    static final Map<String, String> REASONS = Map.of(
            "OUT_OF_STOCK", "seller_cancel_out_of_stock",
            "CUSTOMER_REQUEST", "seller_cancel_buyer_request",
            "UNDELIVERABLE_AREA", "seller_cancel_unreachable_address");

    private final TiktokShopClient client;
    private final TiktokTokenManager tokens;

    public TiktokOrderStatusPusher(TiktokShopClient client, TiktokTokenManager tokens) {
        this.client = client;
        this.tokens = tokens;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public String confirm(String externalOrderId) {
        return call("xác nhận", externalOrderId, () -> {
            String shopId = shopId();
            List<TiktokModels.Order> found = client.getOrders(shopId, List.of(externalOrderId));
            if (found.isEmpty()) {
                throw new OrderStatusPushFailed("TikTok không thấy đơn " + externalOrderId, null);
            }
            List<TiktokModels.OrderPackage> packages = found.getFirst().packages();
            if (packages == null || packages.isEmpty() || packages.getFirst().id() == null) {
                throw new OrderStatusPushFailed("Đơn TikTok " + externalOrderId + " chưa có package để giao", null);
            }
            client.shipPackage(shopId, packages.getFirst().id());
            return AFTER_SHIP;
        });
    }

    @Override
    public void cancel(String externalOrderId, String reason) {
        String tiktokReason = REASONS.get(reason);
        if (tiktokReason == null) {
            throw new OrderStatusPushFailed("Lý do huỷ " + reason + " không có mã tương ứng trên TikTok", null);
        }
        call("huỷ", externalOrderId, () -> client.cancelOrder(shopId(), externalOrderId, tiktokReason));
    }

    private String shopId() {
        return tokens.activeShopId()
                .orElseThrow(() -> new OrderStatusPushFailed("Chưa có shop TikTok nào ủy quyền", null));
    }

    private interface Call<T> {
        T run();
    }

    private static <T> T call(String action, String orderId, Call<T> body) {
        try {
            return body.run();
        } catch (OrderStatusPushFailed e) {
            throw e;
        } catch (TiktokApiException | NotAuthorizedException e) {
            throw new OrderStatusPushFailed("TikTok từ chối " + action + " đơn " + orderId + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new OrderStatusPushFailed("Không gọi được TikTok để " + action + " đơn " + orderId + ": " + e, e);
        }
    }
}
