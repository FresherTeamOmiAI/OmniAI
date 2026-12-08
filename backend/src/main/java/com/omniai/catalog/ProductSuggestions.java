package com.omniai.catalog;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Thẻ sản phẩm cho các dòng gợi ý trong câu trả lời của chat widget (US-43, T-43.3). Widget không còn tải cả catalog
 * để ghép ảnh: backend tra đúng các SKU AI Brain gợi ý, 1 câu SQL. Owner: LucVT.
 *
 * <p>T-58.1: thẻ đã tra nhớ ngắn hạn trong {@link CatalogReadCache} (xoá khi sản phẩm đổi). SKU đã nhớ đủ thì không mở
 * transaction, không mượn kết nối DB (DB ở xa: ~8 vòng mạng mỗi lần tra).
 */
@Service
public class ProductSuggestions {

    /** Khớp {@code MAX_CARD_PRODUCTS} của ai-brain. */
    public static final int MAX_CARDS = 5;

    private final ProductRepository products;
    private final CatalogReadCache cache;
    private final TransactionTemplate readOnly;

    @Autowired
    public ProductSuggestions(ProductRepository products, CatalogReadCache cache, PlatformTransactionManager txManager) {
        this.products = products;
        this.cache = cache;
        this.readOnly = new TransactionTemplate(txManager);
        this.readOnly.setReadOnly(true);
    }

    /** Thẻ theo đúng thứ tự SKU, bỏ trùng, bỏ SKU không có hoặc đã ẩn, tối đa {@link #MAX_CARDS}. */
    public List<ProductCard> cards(List<String> skus) {
        List<String> wanted = skus == null ? List.of() : skus.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(sku -> !sku.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .stream().limit(MAX_CARDS).toList();
        if (wanted.isEmpty()) {
            return List.of();
        }
        Map<String, ProductCard> found = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String sku : wanted) {
            cache.cards().get(sku).ifPresentOrElse(card -> found.put(sku, card), () -> missing.add(sku));
        }
        if (!missing.isEmpty()) {
            List<ProductCard> loaded = readOnly.execute(status -> products.findAllBySkuInAndActiveTrue(missing).stream()
                    .map(ProductCard::of)
                    .toList());
            for (ProductCard card : loaded == null ? List.<ProductCard>of() : loaded) {
                found.putIfAbsent(card.sku(), card);
                cache.cards().put(card.sku(), card);
            }
        }
        return wanted.stream().map(found::get).filter(Objects::nonNull).toList();
    }
}
