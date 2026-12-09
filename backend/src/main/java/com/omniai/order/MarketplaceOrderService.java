package com.omniai.order;

import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Lưu đơn từ Shopee, TikTok Shop về hub (T-51.3, US-51, V25). Owner: TuTM.
 * <ul>
 *   <li>Chống trùng theo (kênh, mã đơn sàn): sàn gửi lại webhook hay hub lấy lại chi tiết thì vẫn 1 đơn. 2 webhook
 *       của cùng đơn tới đồng thời thì bên chậm dính unique và ném lỗi; bên gọi thử lại sẽ đi nhánh cập nhật.</li>
 *   <li>Webhook đến sai thứ tự: chỉ ghi khi {@code update_time} của sàn không cũ hơn lần ghi trước.</li>
 *   <li>Dòng đơn gắn sản phẩm hub theo SKU (kể cả SKU đang ẩn); không có thì {@code product_id} null.</li>
 *   <li>Người nhận (V33, T-37.3): lưu bản mới nhất sàn trả, kể cả khi trạng thái không đổi; dùng cho hồ sơ danh
 *       tính (US-37).</li>
 *   <li>Trạng thái lạ (sàn thêm trạng thái mới) vẫn lưu nguyên văn + log cảnh báo, không làm mất đơn
 *       ({@link MarketplaceOrderStatuses}, T-57.5).</li>
 *   <li>Trừ tồn / cộng lại khi huỷ: {@link MarketplaceStockListener} (T-51.4) nghe {@link MarketplaceOrderEvents}
 *       trong cùng transaction.</li>
 * </ul>
 */
@Service
public class MarketplaceOrderService {

    private static final Logger log = LoggerFactory.getLogger(MarketplaceOrderService.class);

    public enum Outcome { CREATED, UPDATED, UNCHANGED, STALE }

    public record Saved(long orderId, Outcome outcome) {
    }

    private final CustomerOrderRepository orders;
    private final ProductRepository products;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public MarketplaceOrderService(CustomerOrderRepository orders, ProductRepository products,
                                   ApplicationEventPublisher events, Clock clock) {
        this.orders = orders;
        this.products = products;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public Saved save(MarketplaceOrder in) {
        validate(in);
        String status = MarketplaceOrderStatuses.normalize(in.status());
        if (!MarketplaceOrderStatuses.isKnown(in.channel(), status)) {
            log.warn("Đơn {} {}: trạng thái lạ '{}', vẫn lưu. Cần bổ sung MarketplaceOrderStatuses", in.channel(),
                    in.externalOrderId(), status);
        }
        if (!status.equals(in.status())) {
            in = in.withStatus(status);
        }
        Optional<CustomerOrder> existing = orders.findByChannelCodeAndExternalOrderId(in.channel(), in.externalOrderId());
        return existing.isPresent() ? update(existing.get(), in) : create(in);
    }

    private Saved create(MarketplaceOrder in) {
        Instant now = clock.instant();
        CustomerOrder order = new CustomerOrder();
        order.setChannelCode(in.channel());
        order.setExternalOrderId(in.externalOrderId());
        order.setBuyerExternalId(blankToNull(in.buyerExternalId()));
        order.setRecipient(in.recipient());
        order.setStatus(in.status());
        order.setTotalAmount(in.totalAmount());
        order.setCreatedAt(in.createdAt() != null ? in.createdAt() : now);
        order.setChannelUpdatedAt(in.updatedAt());
        order.setUpdatedAt(now);
        List<OrderItem> items = new ArrayList<>();
        for (MarketplaceOrder.Line line : in.lines()) {
            Long productId = products.findBySku(line.sku()).map(Product::getId).orElse(null);
            if (productId == null) {
                log.warn("Đơn {} {}: SKU {} không có trên hub, lưu dòng không gắn sản phẩm", in.channel(),
                        in.externalOrderId(), line.sku());
            }
            items.add(new OrderItem(productId, line.sku(), line.productName(), line.unitPrice(), line.quantity(),
                    line.unitPrice() * line.quantity()));
        }
        order.setItems(items);
        CustomerOrder saved = orders.saveAndFlush(order);
        events.publishEvent(new MarketplaceOrderEvents.Received(saved.getId(), in.channel(), in.externalOrderId(),
                in.status(), lines(saved)));
        log.info("Đơn {} {} về hub: id={}, {} dòng, {} đ, {}", in.channel(), in.externalOrderId(), saved.getId(),
                items.size(), in.totalAmount(), in.status());
        return new Saved(saved.getId(), Outcome.CREATED);
    }

    private Saved update(CustomerOrder order, MarketplaceOrder in) {
        Instant known = order.getChannelUpdatedAt();
        if (known != null && in.updatedAt() != null && in.updatedAt().isBefore(known)) {
            log.info("Đơn {} {}: bỏ qua dữ liệu cũ ({} < {})", in.channel(), in.externalOrderId(), in.updatedAt(), known);
            return new Saved(order.getId(), Outcome.STALE);
        }
        // Người nhận: TikTok chỉ trả từ AWAITING_SHIPMENT, khách có thể đổi địa chỉ trước khi giao. Lấy bản mới nhất,
        // sàn không trả thì giữ bản cũ. Không phát sự kiện: tồn kho không phụ thuộc người nhận.
        // Đã ghi dữ liệu của lần này thì nâng mốc update_time, để webhook cũ hơn đến sau không ghi đè.
        if (in.recipient() != null && !in.recipient().equals(order.getRecipient())) {
            order.setRecipient(in.recipient());
            if (in.updatedAt() != null) {
                order.setChannelUpdatedAt(in.updatedAt());
            }
            order.setUpdatedAt(clock.instant());
        }
        String from = order.getStatus();
        if (from.equals(in.status())) {
            return new Saved(order.getId(), Outcome.UNCHANGED);
        }
        order.setStatus(in.status());
        order.setChannelUpdatedAt(in.updatedAt());
        order.setUpdatedAt(clock.instant());
        if (order.getBuyerExternalId() == null) {
            order.setBuyerExternalId(blankToNull(in.buyerExternalId()));
        }
        events.publishEvent(new MarketplaceOrderEvents.StatusChanged(order.getId(), in.channel(), in.externalOrderId(),
                from, in.status(), lines(order)));
        log.info("Đơn {} {}: {} → {}", in.channel(), in.externalOrderId(), from, in.status());
        return new Saved(order.getId(), Outcome.UPDATED);
    }

    private static List<MarketplaceOrderEvents.Line> lines(CustomerOrder order) {
        return order.getItems().stream()
                .map(i -> new MarketplaceOrderEvents.Line(i.getProductId(), i.getSku(), i.getQuantity()))
                .toList();
    }

    private static void validate(MarketplaceOrder in) {
        if (in.channel() == null || "WEB".equals(in.channel())) {
            throw new IllegalArgumentException("Đơn sàn phải là SHOPEE hoặc TIKTOK");
        }
        if (in.externalOrderId() == null || in.externalOrderId().isBlank()) {
            throw new IllegalArgumentException("Thiếu mã đơn của sàn");
        }
        if (in.status() == null || in.status().isBlank()) {
            throw new IllegalArgumentException("Thiếu trạng thái đơn");
        }
        for (MarketplaceOrder.Line line : in.lines()) {
            if (line.quantity() < 1 || line.unitPrice() < 0 || line.sku() == null || line.sku().isBlank()) {
                throw new IllegalArgumentException("Dòng đơn không hợp lệ: " + line);
            }
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
