package com.omniai.catalog;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-58.1: thẻ sản phẩm nhớ ngắn hạn, lần 2 không tra DB cũng không mở transaction; sản phẩm đổi (sau commit) thì xoá
 * hết để lần sau đọc số mới; TTL 0 thì không nhớ.
 */
class CatalogReadCacheTest {

    private static final ProductCard CERAVE = new ProductCard(1L, "CERA-CLE-01", "CeraVe", "Foaming Cleanser",
            "cleanser", "oily", null, Map.of("WEB", 369_000L), 20);

    private static Product product() {
        Product p = mock(Product.class);
        when(p.getId()).thenReturn(1L);
        when(p.getSku()).thenReturn("CERA-CLE-01");
        when(p.getBrand()).thenReturn("CeraVe");
        when(p.getName()).thenReturn("Foaming Cleanser");
        when(p.getCategory()).thenReturn("cleanser");
        when(p.getSkinTypes()).thenReturn("oily");
        when(p.getPrices()).thenReturn(Map.of("WEB", 369_000L));
        when(p.getStock()).thenReturn(20);
        return p;
    }

    private static PlatformTransactionManager countingTx() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        TransactionStatus status = new SimpleTransactionStatus();
        when(tx.getTransaction(any())).thenReturn(status);
        return tx;
    }

    @Test
    void secondLookupNeedsNoDatabaseUntilAProductChanges() {
        ProductRepository repository = mock(ProductRepository.class);
        Product cerave = product();
        when(repository.findAllBySkuInAndActiveTrue(anyCollection())).thenReturn(List.of(cerave));
        CatalogReadCache cache = new CatalogReadCache(Duration.ofSeconds(30));
        PlatformTransactionManager tx = countingTx();
        ProductSuggestions suggestions = new ProductSuggestions(repository, cache, tx);

        assertThat(suggestions.cards(List.of("CERA-CLE-01"))).extracting(ProductCard::sku).containsExactly("CERA-CLE-01");
        assertThat(suggestions.cards(List.of("CERA-CLE-01", "KHONG-CO-01"))).hasSize(1);
        verify(repository, times(2)).findAllBySkuInAndActiveTrue(anyCollection()); // lần 2 chỉ tra SKU chưa nhớ
        assertThat(suggestions.cards(List.of("CERA-CLE-01"))).hasSize(1);
        verify(tx, times(2)).getTransaction(any()); // đã nhớ đủ: không mở transaction

        cache.onProductChanged(new ProductChanged(1L));
        suggestions.cards(List.of("CERA-CLE-01"));
        verify(repository, times(3)).findAllBySkuInAndActiveTrue(anyCollection());
    }

    @Test
    void zeroTtlDisablesTheCache() {
        CatalogReadCache cache = new CatalogReadCache(Duration.ZERO);
        cache.cards().put("CERA-CLE-01", CERAVE);
        assertThat(cache.cards().get("CERA-CLE-01")).isEmpty();
    }

    @Test
    void priceStockLookupIsClearedWithTheCards() {
        CatalogReadCache cache = new CatalogReadCache(Duration.ofSeconds(30));
        cache.cards().put("CERA-CLE-01", CERAVE);
        cache.priceStock().put("CERA-CLE-01", mock(ProductController.PriceStockView.class));
        cache.onProductChanged(new ProductChanged(1L));
        assertThat(cache.cards().size()).isZero();
        assertThat(cache.priceStock().size()).isZero();
    }
}
