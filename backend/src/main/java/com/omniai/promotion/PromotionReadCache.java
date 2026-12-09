package com.omniai.promotion;

import com.omniai.catalog.ProductChanged;
import com.omniai.common.TtlCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Danh sách khuyến mãi public ({@code GET /api/promotions}, ai-brain gọi mỗi câu hỏi sale) nhớ ngắn hạn (T-58.1).
 *
 * <p>DB ở xa (Supabase ~170 ms mỗi câu SQL) thì 1 lần đọc mất ~1,8 s và từng làm brain quá hạn ("chưa xem được khuyến
 * mãi", bench 08/12). Xoá hết sau khi khuyến mãi đổi ({@link PromotionChanged}) hoặc sản phẩm đổi ({@link ProductChanged}:
 * dòng flash sale có giá niêm yết của sản phẩm). Khuyến mãi tới giờ bắt đầu / kết thúc thì chậm tối đa 1 TTL
 * ({@code omniai.promotion.read-cache-ttl}, mặc định 30 s). TTL 0 = tắt.
 */
@Component
public class PromotionReadCache {

    private final TtlCache<String, List<PromotionView>> visible;

    public PromotionReadCache(@Value("${omniai.promotion.read-cache-ttl:30s}") Duration ttl) {
        this.visible = new TtlCache<>(ttl);
    }

    static String key(String channel, String sku, Integer upcomingDays) {
        return norm(channel) + "|" + norm(sku) + "|" + (upcomingDays == null ? 0 : upcomingDays);
    }

    private static String norm(String value) {
        return value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
    }

    Optional<List<PromotionView>> get(String key) {
        return visible.get(key);
    }

    void put(String key, List<PromotionView> views) {
        visible.put(key, List.copyOf(views));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onPromotionChanged(PromotionChanged event) {
        visible.clear();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onProductChanged(ProductChanged event) {
        visible.clear();
    }

    int size() {
        return visible.size();
    }
}
