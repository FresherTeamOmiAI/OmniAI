package com.omniai.catalog;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tồn kho hub theo đơn từ sàn (US-51, T-51.4). Hub là nguồn tồn duy nhất: đơn Shopee/TikTok về thì trừ tồn hub,
 * rồi phát {@link ProductChanged} để module sync xếp gửi tồn mới ra <b>mọi</b> sàn (dòng STOCK, chống gửi trùng
 * bằng hash). Bên nhận đơn (T-51.3) gọi {@link #applyMarketplaceOrder} trong cùng transaction lưu đơn.
 *
 * <p>Mỗi (kênh, mã đơn sàn) chỉ trừ 1 lần: dòng {@code stock_order} chèn bằng ON CONFLICT DO NOTHING, nên gửi lại
 * cùng đơn, kể cả 2 request đồng thời, chỉ có 1 lần trừ. Tồn không xuống âm: đơn trên sàn đã chốt nên vẫn nhận,
 * trừ tới 0 và ghi cảnh báo bán vượt.
 */
@Service
public class StockService {

    private static final Logger log = LoggerFactory.getLogger(StockService.class);

    public record OrderLine(String sku, int quantity) {
    }

    /** {@code duplicate} = đơn đã trừ trước đó, lần này không làm gì. {@code unknownSkus}: SKU hub không có. */
    public record Result(boolean duplicate, Map<String, Integer> deducted, List<String> unknownSkus,
                         List<String> oversoldSkus) {
    }

    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    @PersistenceContext
    private EntityManager em;

    public StockService(JdbcTemplate jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public Result applyMarketplaceOrder(String channel, String externalOrderId, List<OrderLine> lines) {
        if (channel == null || channel.isBlank() || externalOrderId == null || externalOrderId.isBlank()) {
            throw new IllegalArgumentException("Cần kênh và mã đơn sàn");
        }
        Map<String, Integer> bySku = new TreeMap<>();
        for (OrderLine l : lines) {
            if (l.sku() == null || l.sku().isBlank() || l.quantity() <= 0) {
                throw new IllegalArgumentException("Dòng đơn cần SKU và số lượng > 0: " + l);
            }
            bySku.merge(l.sku().trim(), l.quantity(), Integer::sum);
        }
        int inserted = jdbc.update("INSERT INTO stock_order (channel_code, external_order_id) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", channel, externalOrderId);
        if (inserted == 0) {
            log.info("Đơn {} {} đã trừ tồn trước đó, bỏ qua", channel, externalOrderId);
            return new Result(true, Map.of(), List.of(), List.of());
        }

        // Khoá các dòng product theo thứ tự id để 2 đơn chung sản phẩm không deadlock.
        Map<Long, String> skuById = new TreeMap<>();
        Map<String, Integer> deducted = new TreeMap<>();
        List<String> unknown = new ArrayList<>();
        List<String> oversold = new ArrayList<>();
        for (String sku : bySku.keySet()) {
            List<Long> ids = jdbc.queryForList("SELECT id FROM product WHERE sku = ?", Long.class, sku);
            if (ids.isEmpty()) {
                unknown.add(sku);
            } else {
                skuById.put(ids.get(0), sku);
            }
        }
        for (Map.Entry<Long, String> e : skuById.entrySet()) {
            long id = e.getKey();
            String sku = e.getValue();
            int want = bySku.get(sku);
            // refresh + khoá: đọc tồn mới nhất kể cả khi bên gọi đã nạp Product này trong cùng transaction,
            // để listener sync (đọc qua JPA) thấy đúng tồn sau khi trừ.
            Product p = em.find(Product.class, id);
            em.refresh(p, LockModeType.PESSIMISTIC_WRITE);
            int before = p.getStock();
            int take = Math.min(before, want);
            p.setStock(before - take);
            em.flush();
            jdbc.update("INSERT INTO stock_order_line (channel_code, external_order_id, product_id, requested, deducted) "
                    + "VALUES (?, ?, ?, ?, ?)", channel, externalOrderId, id, want, take);
            deducted.put(sku, take);
            if (take < want) {
                oversold.add(sku);
                log.warn("Bán vượt tồn: đơn {} {} cần {} x {} nhưng hub chỉ còn {}", channel, externalOrderId, want,
                        sku, before);
            }
            if (take > 0) {
                events.publishEvent(new ProductChanged(id));
            }
        }
        if (!unknown.isEmpty()) {
            log.warn("Đơn {} {} có SKU hub không có: {}", channel, externalOrderId, unknown);
        }
        return new Result(false, deducted, unknown, oversold);
    }

    /**
     * Đơn sàn bị huỷ: cộng lại đúng số đã trừ (kể cả đơn bán vượt chỉ trừ một phần), đúng 1 lần (DEDUCTED -> RESTORED).
     * Đơn chưa từng trừ hoặc đã cộng lại thì không làm gì. Phát {@link ProductChanged} để đẩy tồn mới ra các sàn.
     *
     * @return số sản phẩm được cộng lại tồn
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int restoreMarketplaceOrder(String channel, String externalOrderId) {
        int marked = jdbc.update("UPDATE stock_order SET status = 'RESTORED' WHERE channel_code = ? "
                + "AND external_order_id = ? AND status = 'DEDUCTED'", channel, externalOrderId);
        if (marked == 0) {
            return 0;
        }
        Map<Long, Integer> back = new TreeMap<>();
        jdbc.query("SELECT product_id, deducted FROM stock_order_line WHERE channel_code = ? AND external_order_id = ? "
                + "AND deducted > 0", rs -> {
            back.put(rs.getLong(1), rs.getInt(2));
        }, channel, externalOrderId);
        for (Map.Entry<Long, Integer> e : back.entrySet()) {
            Product p = em.find(Product.class, e.getKey());
            if (p == null) {
                continue;
            }
            em.refresh(p, LockModeType.PESSIMISTIC_WRITE);
            p.setStock(p.getStock() + e.getValue());
            em.flush();
            events.publishEvent(new ProductChanged(e.getKey()));
        }
        log.info("Đơn {} {} huỷ: cộng lại tồn {} sản phẩm", channel, externalOrderId, back.size());
        return back.size();
    }
}
