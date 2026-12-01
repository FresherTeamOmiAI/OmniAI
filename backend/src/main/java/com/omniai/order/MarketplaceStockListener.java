package com.omniai.order;

import com.omniai.catalog.StockService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Nối đơn sàn về hub (T-51.3) với tồn kho hub (T-51.4, US-51). Chạy đồng bộ trong transaction lưu đơn: đơn và tồn
 * cùng commit hoặc cùng rollback; sàn gửi lại webhook thì {@link StockService} chống trừ trùng theo (kênh, mã đơn).
 * <ul>
 *   <li>Đơn mới, chưa huỷ (kể cả chưa thanh toán: giữ hàng như sàn): trừ tồn.</li>
 *   <li>Đơn chuyển sang huỷ: cộng lại đúng số đã trừ.</li>
 * </ul>
 */
@Component
public class MarketplaceStockListener {

    /** Trạng thái huỷ của TikTok Shop và Shopee (dùng chung tên). */
    static final Set<String> CANCELLED = Set.of("CANCELLED");

    private final StockService stock;

    public MarketplaceStockListener(StockService stock) {
        this.stock = stock;
    }

    @EventListener
    public void onReceived(MarketplaceOrderEvents.Received event) {
        if (CANCELLED.contains(event.status())) {
            return;
        }
        stock.applyMarketplaceOrder(event.channel(), event.externalOrderId(), toLines(event.lines()));
    }

    @EventListener
    public void onStatusChanged(MarketplaceOrderEvents.StatusChanged event) {
        if (CANCELLED.contains(event.toStatus()) && !CANCELLED.contains(event.fromStatus())) {
            stock.restoreMarketplaceOrder(event.channel(), event.externalOrderId());
        }
    }

    /** Chỉ dòng gắn được sản phẩm hub; gộp theo SKU. */
    private static List<StockService.OrderLine> toLines(List<MarketplaceOrderEvents.Line> lines) {
        Map<String, Integer> bySku = new TreeMap<>();
        lines.stream().filter(l -> l.productId() != null && l.sku() != null)
                .forEach(l -> bySku.merge(l.sku(), l.quantity(), Integer::sum));
        return bySku.entrySet().stream().map(e -> new StockService.OrderLine(e.getKey(), e.getValue()))
                .filter(Objects::nonNull).toList();
    }
}
