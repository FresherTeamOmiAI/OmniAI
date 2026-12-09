package com.omniai.catalog;

import com.omniai.common.TtlCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;

/**
 * Thẻ sản phẩm (câu chat WEB) và giá / tồn theo SKU (tool của ai-brain) nhớ ngắn hạn (T-58.1, decisions #97).
 *
 * <p>Mỗi lần tra trên DB ở xa tốn ~8 vòng mạng (sản phẩm + hãng, ảnh, loại da, vấn đề da, giá, thành phần). Mọi thay đổi
 * sản phẩm, giá, tồn, ẩn / hiện đều phát {@link ProductChanged} trong transaction (ProductService, StockService); cache
 * xoá hết SAU khi transaction đó commit, nên trên 1 instance không bao giờ trả số cũ. Nhiều instance thì instance khác
 * có thể trả số cũ tối đa {@code omniai.catalog.read-cache-ttl} (mặc định 30 s). TTL 0 = tắt.
 */
@Component
public class CatalogReadCache {

    private final TtlCache<String, ProductCard> cards;
    private final TtlCache<String, ProductController.PriceStockView> priceStock;

    public CatalogReadCache(@Value("${omniai.catalog.read-cache-ttl:30s}") Duration ttl) {
        this.cards = new TtlCache<>(ttl);
        this.priceStock = new TtlCache<>(ttl);
    }

    TtlCache<String, ProductCard> cards() {
        return cards;
    }

    TtlCache<String, ProductController.PriceStockView> priceStock() {
        return priceStock;
    }

    /** Sau commit (hoặc ngay nếu không có transaction): thay đổi đã thấy được ở lần đọc sau. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onProductChanged(ProductChanged event) {
        clear();
    }

    public void clear() {
        cards.clear();
        priceStock.clear();
    }
}
