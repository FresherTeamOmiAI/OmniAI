package com.omniai.sim.tiktok.order;

import com.omniai.sim.tiktok.SimProperties;
import com.omniai.sim.tiktok.common.ApiException;
import com.omniai.sim.tiktok.common.Ids;
import com.omniai.sim.tiktok.common.TiktokErrorCode;
import com.omniai.sim.tiktok.event.WebhookDispatcher;
import com.omniai.sim.tiktok.event.WebhookType;
import com.omniai.sim.tiktok.order.OrderModels.LineItem;
import com.omniai.sim.tiktok.order.OrderModels.Order;
import com.omniai.sim.tiktok.order.OrderModels.OrderPage;
import com.omniai.sim.tiktok.order.OrderModels.OrderStatusChange;
import com.omniai.sim.tiktok.order.OrderModels.Payment;
import com.omniai.sim.tiktok.order.OrderModels.Pricing;
import com.omniai.sim.tiktok.order.OrderModels.RecipientAddress;
import com.omniai.sim.tiktok.order.OrderModels.SearchRequest;
import com.omniai.sim.tiktok.product.ProductCatalog;
import com.omniai.sim.tiktok.product.ProductModels.StoredSku;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Đơn hàng giả lập của shop (T-51.2, US-51). Buyer đặt đơn qua {@code POST /sim/orders} (trang /ui hoặc bench):
 * sàn giữ hàng (trừ tồn SKU đã nhận từ hub ở US-50), lưu đơn, bắn webhook ORDER_STATUS_CHANGE (type 1). Hub nhận
 * webhook rồi gọi Get Order Detail để lấy đơn đầy đủ, như với sàn thật. Đổi trạng thái cũng bắn webhook; huỷ thì
 * trả hàng về tồn.
 */
@Component
public class OrderBook {

    static final String VND = "VND";
    static final int MAX_QUANTITY = 20;
    static final int MAX_DETAIL_IDS = 50;
    static final int MAX_PAGE_SIZE = 100;
    static final String DEFAULT_STATUS = "AWAITING_SHIPMENT";

    /** 1 dòng buyer chọn: SKU của hub ({@code seller_sku}) + số lượng. */
    public record Item(String sellerSku, int quantity) {
    }

    private final ProductCatalog products;
    private final WebhookDispatcher webhooks;
    private final SimProperties props;
    private final Clock clock;
    private final Map<String, Order> orders = new ConcurrentHashMap<>();
    private final Map<String, String> vouchers = new ConcurrentHashMap<>();

    public OrderBook(ProductCatalog products, WebhookDispatcher webhooks, SimProperties props, Clock clock) {
        this.products = products;
        this.webhooks = webhooks;
        this.props = props;
        this.clock = clock;
    }

    /**
     * Buyer đặt đơn. Giá lấy theo giá SKU trên sàn (giá hub đã đẩy). Không đủ tồn hoặc SKU chưa có trên sàn thì
     * {@link IllegalArgumentException} (400 ở API /sim), không trừ tồn phần nào.
     */
    public synchronized Order place(String buyerUserId, List<Item> items, String buyerMessage, String status) {
        return place(buyerUserId, items, buyerMessage, status, Pricing.NONE);
    }

    /**
     * Như trên, kèm phí ship, giảm giá của shop và hạn giao (T-59.4). {@code total = sub_total - seller_discount +
     * shipping_fee}; giảm giá không vượt tiền hàng.
     */
    public synchronized Order place(String buyerUserId, List<Item> items, String buyerMessage, String status,
                                    Pricing pricing) {
        Pricing p = pricing == null ? Pricing.NONE : pricing;
        if (p.shippingFee() < 0 || p.sellerDiscount() < 0) {
            throw new IllegalArgumentException("shipping_fee và seller_discount không được âm");
        }
        if (buyerUserId == null || buyerUserId.isBlank()) {
            throw new IllegalArgumentException("buyer_user_id là bắt buộc");
        }
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("items là bắt buộc");
        }
        String initial = status == null || status.isBlank() ? DEFAULT_STATUS : status;
        if (!List.of("UNPAID", "AWAITING_SHIPMENT").contains(initial)) {
            throw new IllegalArgumentException("Đơn mới chỉ ở UNPAID hoặc AWAITING_SHIPMENT");
        }

        Map<String, Integer> merged = new LinkedHashMap<>();
        for (Item item : items) {
            if (item == null || item.sellerSku() == null || item.sellerSku().isBlank()) {
                throw new IllegalArgumentException("Thiếu seller_sku");
            }
            if (item.quantity() < 1 || item.quantity() > MAX_QUANTITY) {
                throw new IllegalArgumentException("quantity phải từ 1 tới " + MAX_QUANTITY);
            }
            merged.merge(item.sellerSku().trim(), item.quantity(), Integer::sum);
        }
        List<ProductCatalog.SkuHit> hits = new ArrayList<>();
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            ProductCatalog.SkuHit hit = products.findBySellerSku(e.getKey())
                    .orElseThrow(() -> new IllegalArgumentException("SKU " + e.getKey() + " chưa có trên sàn (hub chưa đẩy)"));
            if (!"ACTIVATE".equals(hit.product().status())) {
                throw new IllegalArgumentException("Sản phẩm của SKU " + e.getKey() + " đang ẩn trên sàn");
            }
            if (hit.sku().quantity() < e.getValue()) {
                throw new IllegalArgumentException("SKU " + e.getKey() + " chỉ còn " + hit.sku().quantity());
            }
            hits.add(hit);
        }

        long now = clock.instant().getEpochSecond();
        List<LineItem> lines = new ArrayList<>();
        long subTotal = 0;
        int i = 0;
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            ProductCatalog.SkuHit hit = hits.get(i++);
            StoredSku sku = products.reserve(hit.product().id(), hit.sku().id(), e.getValue());
            for (int n = 0; n < e.getValue(); n++) {
                lines.add(new LineItem(Ids.next(), sku.id(), hit.product().id(), hit.product().title(), "Default",
                        sku.sellerSku(), sku.priceAmount(), sku.priceAmount(), VND, displayStatus(initial)));
                subTotal += parseAmount(sku.priceAmount());
            }
        }
        long discount = Math.min(p.sellerDiscount(), subTotal);
        String sub = Long.toString(subTotal);
        Payment payment = new Payment(VND, sub, Long.toString(p.shippingFee()), Long.toString(discount), "0",
                Long.toString(subTotal - discount + p.shippingFee()), sub);
        boolean paid = !"UNPAID".equals(initial);
        Order order = new Order(Ids.next(), initial, buyerUserId.trim(),
                buyerMessage == null ? "" : buyerMessage, anonymizedEmail(buyerUserId), now, paid ? now : null, now,
                payment, paid ? address(buyerUserId) : null, List.copyOf(lines),
                List.of(new OrderModels.OrderPackage(Ids.next())), null, null, null, p.deliveryDueTime());
        orders.put(order.id(), order);
        if (p.voucherCode() != null && !p.voucherCode().isBlank()) {
            vouchers.put(order.id(), p.voucherCode().trim());
        }
        notifyChange(order);
        return order;
    }

    /** Sàn đổi trạng thái đơn (buyer trả tiền, giao hàng, huỷ...). Huỷ thì trả hàng về tồn. */
    public synchronized Order changeStatus(String orderId, String status) {
        return changeStatus(orderId, status, null, null);
    }

    /**
     * Ship Package (T-53.2): shop xác nhận giao package của đơn đang {@code AWAITING_SHIPMENT} → {@code AWAITING_COLLECTION}
     * (chờ đơn vị vận chuyển lấy hàng), ghi {@code rts_time}, bắn ORDER_STATUS_CHANGE.
     */
    public synchronized Order shipPackage(String packageId) {
        Order order = orders.values().stream()
                .filter(o -> o.packages() != null && o.packages().stream().anyMatch(p -> p.id().equals(packageId)))
                .findFirst()
                .orElseThrow(() -> new ApiException(TiktokErrorCode.FULFILL_INVALID_PARAM, "package_id " + packageId + "."));
        if (!"AWAITING_SHIPMENT".equals(order.status())) {
            throw new ApiException(TiktokErrorCode.FULFILL_SHIP_FAILED, "Order status is " + order.status() + ".");
        }
        return changeStatus(order.id(), "AWAITING_COLLECTION", null, null);
    }

    /** Lý do seller huỷ simulator nhận (giả định, chờ đối chiếu trang cancel-reasons của docv2). */
    static final java.util.Set<String> SELLER_CANCEL_REASONS = java.util.Set.of(
            "seller_cancel_out_of_stock", "seller_cancel_buyer_request", "seller_cancel_unreachable_address");

    /**
     * Cancel Order (Return &amp; Refund, T-53.2): seller huỷ đơn chưa giao cho vận chuyển. Huỷ ngay (sàn thật có thể
     * cần buyer đồng ý với đơn đã trả tiền), trả hàng về tồn, bắn ORDER_STATUS_CHANGE.
     */
    public synchronized OrderModels.CancelResult cancelBySeller(String orderId, String reason) {
        Order order = orderId == null ? null : orders.get(orderId);
        if (order == null) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "order_id " + orderId + ".");
        }
        if (reason == null || !SELLER_CANCEL_REASONS.contains(reason)) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "cancel_reason must be one of " + SELLER_CANCEL_REASONS + ".");
        }
        if (!List.of("UNPAID", "ON_HOLD", "AWAITING_SHIPMENT", "AWAITING_COLLECTION").contains(order.status())) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "Order in status " + order.status() + " cannot be cancelled.");
        }
        changeStatus(orderId, "CANCELLED", "SELLER", reason);
        return new OrderModels.CancelResult(Ids.next(), "CANCELLATION_REQUEST_COMPLETE");
    }

    private Order changeStatus(String orderId, String status, String initiator, String cancelReason) {
        Order old = orders.get(orderId);
        if (old == null) {
            throw new IllegalArgumentException("Không có đơn " + orderId);
        }
        if (!OrderModels.STATUSES.contains(status)) {
            throw new IllegalArgumentException("Trạng thái không hợp lệ: " + status);
        }
        if ("CANCELLED".equals(old.status()) || "COMPLETED".equals(old.status())) {
            throw new IllegalArgumentException("Đơn đã " + old.status() + ", không đổi được");
        }
        if ("CANCELLED".equals(status)) {
            for (LineItem line : old.lineItems()) {
                products.release(line.productId(), line.skuId(), 1);
            }
        }
        long now = clock.instant().getEpochSecond();
        boolean paid = old.paidTime() != null || !"UNPAID".equals(status) && !"CANCELLED".equals(status);
        List<LineItem> lines = old.lineItems().stream()
                .map(l -> new LineItem(l.id(), l.skuId(), l.productId(), l.productName(), l.skuName(), l.sellerSku(),
                        l.originalPrice(), l.salePrice(), l.currency(), displayStatus(status)))
                .toList();
        Order updated = new Order(old.id(), status, old.userId(), old.buyerMessage(), old.buyerEmail(), old.createTime(),
                paid ? (old.paidTime() != null ? old.paidTime() : now) : null, now, old.payment(),
                paid && !"ON_HOLD".equals(status) ? address(old.userId()) : null, lines, old.packages(),
                "AWAITING_COLLECTION".equals(status) ? Long.valueOf(now) : old.rtsTime(),
                "CANCELLED".equals(status) ? (initiator != null ? initiator : "SYSTEM") : null,
                "CANCELLED".equals(status) ? cancelReason : null, old.deliveryDueTime());
        orders.put(orderId, updated);
        notifyChange(updated);
        return updated;
    }

    /** Get Order Detail: trả các đơn có trong {@code ids}, bỏ qua id không có (như sàn). */
    public List<Order> detail(List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_DETAIL_IDS) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "ids must have 1 to " + MAX_DETAIL_IDS + " values.");
        }
        return ids.stream().map(String::trim).map(orders::get).filter(o -> o != null).toList();
    }

    /** Get Order List: lọc rồi xếp theo create_time giảm dần, phân trang bằng page_token mờ. */
    public OrderPage search(SearchRequest filter, int pageSize, String pageToken) {
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "page_size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        SearchRequest f = filter == null ? new SearchRequest(null, null, null, null, null, null) : filter;
        List<Order> matched = orders.values().stream()
                .filter(o -> f.orderStatus() == null || f.orderStatus().equals(o.status()))
                .filter(o -> f.createTimeGe() == null || o.createTime() >= f.createTimeGe())
                .filter(o -> f.createTimeLt() == null || o.createTime() < f.createTimeLt())
                .filter(o -> f.updateTimeGe() == null || o.updateTime() >= f.updateTimeGe())
                .filter(o -> f.updateTimeLt() == null || o.updateTime() < f.updateTimeLt())
                .filter(o -> f.buyerUserId() == null || f.buyerUserId().equals(o.userId()))
                .sorted(Comparator.comparingLong(Order::createTime).reversed().thenComparing(Order::id, Comparator.reverseOrder()))
                .toList();
        int from = decodeToken(pageToken);
        int to = Math.min(matched.size(), from + pageSize);
        String next = to < matched.size() ? encodeToken(to) : "";
        return new OrderPage(from >= matched.size() ? List.of() : matched.subList(from, to), next, matched.size());
    }

    public Optional<Order> get(String orderId) {
        return Optional.ofNullable(orders.get(orderId));
    }

    /** Mã voucher lúc đặt (chỉ simulator giữ, docv2 không có trường này ở đơn). */
    public Optional<String> voucherCode(String orderId) {
        return Optional.ofNullable(vouchers.get(orderId));
    }

    public List<Order> all() {
        return orders.values().stream().sorted(Comparator.comparingLong(Order::createTime).reversed()
                .thenComparing(Order::id, Comparator.reverseOrder())).toList();
    }

    public void clear() {
        orders.clear();
        vouchers.clear();
    }

    private void notifyChange(Order order) {
        webhooks.dispatch(props.shop().id(), WebhookType.ORDER_STATUS_CHANGE,
                new OrderStatusChange(order.id(), order.status(), "ON_HOLD".equals(order.status()), order.updateTime()));
    }

    /** {@code line_items[].display_status} theo docv2: TO_SHIP thay cho AWAITING_SHIPMENT... */
    static String displayStatus(String status) {
        return switch (status) {
            case "AWAITING_SHIPMENT", "PARTIALLY_SHIPPING" -> "TO_SHIP";
            case "AWAITING_COLLECTION" -> "SHIPPED";
            case "IN_TRANSIT" -> "TO_RECEIVE";
            default -> status;
        };
    }

    private static long parseAmount(String amount) {
        try {
            return amount == null ? 0 : Math.round(Double.parseDouble(amount));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String anonymizedEmail(String buyerUserId) {
        return "b" + Integer.toHexString(buyerUserId.hashCode()) + "@chat.seller.tiktok.com";
    }

    /**
     * Địa chỉ giả, số điện thoại đã che như sàn. Lộ 3 số cuối (cố định theo người mua) để hub đối chiếu khi khách
     * liên kết bằng mã đơn + 3 số cuối SĐT (US-26).
     */
    static RecipientAddress address(String buyerUserId) {
        return new RecipientAddress("Buyer " + buyerUserId,
                "(+84)9***-**" + String.format("%03d", Math.floorMod(buyerUserId.hashCode(), 1000)),
                "Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh", "VN");
    }

    private static String encodeToken(int offset) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("o:" + offset).getBytes(StandardCharsets.UTF_8));
    }

    private static int decodeToken(String token) {
        if (token == null || token.isBlank()) {
            return 0;
        }
        try {
            String s = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            if (s.startsWith("o:")) {
                return Math.max(0, Integer.parseInt(s.substring(2)));
            }
        } catch (IllegalArgumentException e) {
            // rơi xuống lỗi chung
        }
        throw new ApiException(TiktokErrorCode.INVALID_PARAMS, "page_token is invalid.");
    }
}
