package com.omniai.order;

import com.omniai.catalog.StockService;
import com.omniai.common.PageResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admin xem, xác nhận, huỷ đơn sàn (US-53, T-53.1). Owner: LucVT.
 *
 * <p>Xác nhận / huỷ: khoá dòng đơn, kiểm trạng thái cho phép, gọi {@link OrderStatusPusher} của đúng sàn, sàn nhận thì
 * hub ghi trạng thái mới; huỷ thì cộng lại tồn đã trừ và đẩy tồn mới ra mọi sàn ({@link StockService}). Sàn từ chối
 * hoặc lỗi thì rollback, hub không đổi gì (decisions #58). Webhook trạng thái sàn gửi về sau đó trùng trạng thái nên
 * {@link MarketplaceOrderService} bỏ qua; cộng tồn cũng chỉ 1 lần.
 */
@Service
public class AdminMarketplaceOrderService {

    private static final Logger log = LoggerFactory.getLogger(AdminMarketplaceOrderService.class);

    /** Chờ shop xử lý: xác nhận được. */
    static final Set<String> CONFIRMABLE = Set.of("READY_TO_SHIP", "AWAITING_SHIPMENT");
    /** Chưa giao cho vận chuyển: huỷ được. */
    static final Set<String> CANCELLABLE = Set.of("UNPAID", "ON_HOLD", "READY_TO_SHIP", "AWAITING_SHIPMENT",
            "PROCESSED", "AWAITING_COLLECTION");
    static final Set<String> CANCEL_REASONS = Set.of("OUT_OF_STOCK", "CUSTOMER_REQUEST", "UNDELIVERABLE_AREA");
    static final int MAX_SIZE = 100;

    public record Line(String sku, String productName, long unitPrice, int quantity, boolean onHub) {
    }

    public record AdminOrderView(Long id, String channel, String externalOrderId, String buyer, String status,
                                 long totalAmount, Instant createdAt, Instant updatedAt, List<Line> items,
                                 boolean canConfirm, boolean canCancel) {
    }

    private final CustomerOrderRepository orders;
    private final Map<String, OrderStatusPusher> pushers;
    private final StockService stock;
    private final Clock clock;
    @PersistenceContext
    private EntityManager em;

    public AdminMarketplaceOrderService(CustomerOrderRepository orders, List<OrderStatusPusher> pushers,
                                        StockService stock, Clock clock) {
        this.orders = orders;
        this.pushers = pushers.stream().collect(Collectors.toMap(OrderStatusPusher::channel, Function.identity()));
        this.stock = stock;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminOrderView> list(String channel, String status, int page, int size) {
        Specification<CustomerOrder> spec = (root, q, cb) -> cb.notEqual(root.get("channelCode"), "WEB");
        if (channel != null && !channel.isBlank()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("channelCode"), channel));
        }
        if (status != null && !status.isBlank()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        PageRequest request = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), MAX_SIZE),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<CustomerOrder> found = orders.findAll(spec, request);
        Map<Long, CustomerOrder> withItems = orders.findWithItems(found.map(CustomerOrder::getId).getContent()).stream()
                .collect(Collectors.toMap(CustomerOrder::getId, Function.identity()));
        return PageResponse.of(found.map(o -> view(withItems.getOrDefault(o.getId(), o))));
    }

    @Transactional
    public AdminOrderView confirm(long id) {
        CustomerOrder order = lock(id);
        if (!CONFIRMABLE.contains(order.getStatus())) {
            throw new OrderActionNotAllowed("Đơn đang " + order.getStatus() + ", không xác nhận được");
        }
        OrderStatusPusher pusher = pusher(order);
        String next = push(order, () -> pusher.confirm(order.getExternalOrderId()));
        String from = order.getStatus();
        order.setStatus(next);
        order.setUpdatedAt(clock.instant());
        log.info("Admin xác nhận đơn {} {}: {} → {}", order.getChannelCode(), order.getExternalOrderId(), from, next);
        return view(order);
    }

    @Transactional
    public AdminOrderView cancel(long id, String reason) {
        if (reason == null || !CANCEL_REASONS.contains(reason)) {
            throw new OrderActionNotAllowed("Lý do huỷ phải là một trong " + CANCEL_REASONS);
        }
        CustomerOrder order = lock(id);
        if (!CANCELLABLE.contains(order.getStatus())) {
            throw new OrderActionNotAllowed("Đơn đang " + order.getStatus() + ", không huỷ được");
        }
        OrderStatusPusher pusher = pusher(order);
        push(order, () -> {
            pusher.cancel(order.getExternalOrderId(), reason);
            return null;
        });
        String from = order.getStatus();
        order.setStatus("CANCELLED");
        order.setUpdatedAt(clock.instant());
        int restored = stock.restoreMarketplaceOrder(order.getChannelCode(), order.getExternalOrderId());
        log.info("Admin huỷ đơn {} {} ({}): {} → CANCELLED, cộng lại tồn {} sản phẩm", order.getChannelCode(),
                order.getExternalOrderId(), reason, from, restored);
        return view(order);
    }

    private CustomerOrder lock(long id) {
        CustomerOrder order = em.find(CustomerOrder.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (order == null || "WEB".equals(order.getChannelCode())) {
            throw new OrderNotFound(id);
        }
        return order;
    }

    /** Lỗi của sàn bọc thành {@link OrderStatusPushFailed} (502): transaction rollback, hub không đổi gì. */
    private static <T> T push(CustomerOrder order, java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (OrderStatusPushFailed e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OrderStatusPushFailed(order.getChannelCode() + " không nhận: " + e.getMessage(), e);
        }
    }

    private OrderStatusPusher pusher(CustomerOrder order) {
        OrderStatusPusher pusher = pushers.get(order.getChannelCode());
        if (pusher == null) {
            throw new ChannelNotSupported(order.getChannelCode());
        }
        return pusher;
    }

    private AdminOrderView view(CustomerOrder o) {
        boolean connected = pushers.containsKey(o.getChannelCode());
        List<Line> items = o.getItems().stream()
                .map(i -> new Line(i.getSku(), i.getProductName(), i.getUnitPrice(), i.getQuantity(), i.getProductId() != null))
                .toList();
        return new AdminOrderView(o.getId(), o.getChannelCode(), o.getExternalOrderId(), mask(o.getBuyerExternalId()),
                o.getStatus(), o.getTotalAmount(), o.getCreatedAt(), o.getUpdatedAt(), items,
                connected && CONFIRMABLE.contains(o.getStatus()), connected && CANCELLABLE.contains(o.getStatus()));
    }

    /** Admin chỉ cần nhận ra người mua, không cần đủ id: giữ 3 ký tự cuối. */
    static String mask(String buyer) {
        if (buyer == null || buyer.isBlank()) {
            return null;
        }
        return buyer.length() <= 3 ? "***" : "***" + buyer.substring(buyer.length() - 3);
    }

    public static class OrderNotFound extends RuntimeException {
        public OrderNotFound(long id) {
            super("Không có đơn sàn id=" + id);
        }
    }

    public static class OrderActionNotAllowed extends RuntimeException {
        public OrderActionNotAllowed(String message) {
            super(message);
        }
    }

    public static class ChannelNotSupported extends RuntimeException {
        public ChannelNotSupported(String channel) {
            super("Hub chưa gửi được trạng thái đơn ra " + channel + " (chưa có kết nối)");
        }
    }
}
