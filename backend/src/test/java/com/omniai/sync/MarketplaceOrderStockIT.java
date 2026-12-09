package com.omniai.sync;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRequest;
import com.omniai.catalog.ProductService;
import com.omniai.catalog.StockService;
import com.omniai.catalog.StockService.OrderLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * US-51 (T-51.4): đơn từ sàn về thì trừ tồn hub đúng 1 lần, tồn mới được đẩy ra mọi sàn. Connector giả của
 * {@link ProductSyncIT}, worker gọi tay.
 */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.sync.max-attempts=4",
        "omniai.sync.retry-backoff=1ms", "omniai.tiktok.products.enabled=false",
        "omniai.channels.shopee.sync-enabled=false"})
@Import({TestcontainersConfig.class, ProductSyncIT.Connectors.class})
class MarketplaceOrderStockIT {

    @Autowired
    ProductService productService;
    @Autowired
    StockService stockService;
    @Autowired
    ProductSyncWorker worker;
    @Autowired
    @Qualifier("shopeeConnector")
    ProductSyncIT.ScriptedConnector shopee;
    @Autowired
    @Qualifier("tiktokConnector")
    ProductSyncIT.ScriptedConnector tiktok;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    BrainClient brainClient;

    private final List<Long> created = new ArrayList<>();
    private final Random random = new Random();

    @BeforeEach
    void setUp() {
        shopee.reset();
        tiktok.reset();
        jdbc.update("UPDATE product_channel_sync SET status = 'SYNCED' WHERE status = 'PENDING'");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stock_order WHERE external_order_id LIKE 'IT-%'");
        created.forEach(id -> jdbc.update("DELETE FROM product WHERE id = ?", id));
        created.clear();
    }

    private Product create(int stock) throws InterruptedException {
        StringBuilder sku = new StringBuilder("STOK-");
        for (int i = 0; i < 3; i++) {
            sku.append((char) ('A' + random.nextInt(26)));
        }
        sku.append('-').append(10 + random.nextInt(90));
        Map<String, Long> prices = new LinkedHashMap<>(Map.of("WEB", 250_000L, "SHOPEE", 260_000L, "TIKTOK", 243_000L));
        Product p = productService.create(new ProductRequest(sku.toString(), "Serum tồn kho", "CeraVe", "serum", "oily", "pores",
                "am,pm", "Serum mỏng nhẹ.", "Aqua, Niacinamide, Glycerin", 30, 12, prices, stock, null));
        created.add(p.getId());
        drain(); // sản phẩm lên cả 2 sàn, kèm tồn ban đầu
        shopee.reset();
        tiktok.reset();
        return p;
    }

    private void drain() throws InterruptedException {
        for (int i = 0; i < 10; i++) {
            Thread.sleep(20);
            if (worker.runOnce() == 0) {
                return;
            }
        }
    }

    private int stockOf(Product p) {
        return jdbc.queryForObject("SELECT stock FROM product WHERE id = ?", Integer.class, p.getId());
    }

    private static String orderId() {
        return "IT-" + UUID.randomUUID();
    }

    @Test
    void orderDeductsHubStockAndPushesNewStockToEveryChannel() throws Exception {
        Product a = create(10);
        Product b = create(5);

        StockService.Result r = stockService.applyMarketplaceOrder("SHOPEE", orderId(),
                List.of(new OrderLine(a.getSku(), 2), new OrderLine(b.getSku(), 1), new OrderLine(a.getSku(), 1)));

        assertThat(r.duplicate()).isFalse();
        assertThat(r.deducted()).containsEntry(a.getSku(), 3).containsEntry(b.getSku(), 1);
        assertThat(stockOf(a)).isEqualTo(7);
        assertThat(stockOf(b)).isEqualTo(4);
        drain();
        // Đơn Shopee nhưng tồn hub là chung: cả TikTok cũng nhận tồn mới
        assertThat(shopee.stocks).containsExactlyInAnyOrder("item-" + a.getId() + "=7", "item-" + b.getId() + "=4");
        assertThat(tiktok.stocks).containsExactlyInAnyOrder("item-" + a.getId() + "=7", "item-" + b.getId() + "=4");
        assertThat(shopee.pushes).isEmpty(); // không đẩy lại nội dung sản phẩm
    }

    @Test
    void resentOrderIsNotDeductedTwice() throws Exception {
        Product a = create(10);
        String id = orderId();
        stockService.applyMarketplaceOrder("TIKTOK", id, List.of(new OrderLine(a.getSku(), 4)));
        drain();
        shopee.reset();
        tiktok.reset();

        StockService.Result again = stockService.applyMarketplaceOrder("TIKTOK", id, List.of(new OrderLine(a.getSku(), 4)));

        assertThat(again.duplicate()).isTrue();
        assertThat(stockOf(a)).isEqualTo(6);
        drain();
        assertThat(shopee.stocks).isEmpty();
        assertThat(tiktok.stocks).isEmpty();
        // Cùng mã đơn nhưng khác sàn là đơn khác
        stockService.applyMarketplaceOrder("SHOPEE", id, List.of(new OrderLine(a.getSku(), 1)));
        assertThat(stockOf(a)).isEqualTo(5);
    }

    @Test
    void concurrentDuplicatesDeductOnce() throws Exception {
        Product a = create(10);
        String id = orderId();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<StockService.Result>> results = new ArrayList<>();
        Callable<StockService.Result> call = () -> {
            go.await();
            return stockService.applyMarketplaceOrder("SHOPEE", id, List.of(new OrderLine(a.getSku(), 3)));
        };
        for (int i = 0; i < 4; i++) {
            results.add(pool.submit(call));
        }
        go.countDown();
        int applied = 0;
        for (Future<StockService.Result> f : results) {
            if (!f.get().duplicate()) {
                applied++;
            }
        }
        pool.shutdown();
        assertThat(applied).isEqualTo(1);
        assertThat(stockOf(a)).isEqualTo(7);
    }

    @Test
    void oversoldStopsAtZeroAndUnknownSkuIsReported() throws Exception {
        Product a = create(2);
        String id = orderId();

        StockService.Result r = stockService.applyMarketplaceOrder("SHOPEE", id,
                List.of(new OrderLine(a.getSku(), 5), new OrderLine("KHONG-CO-SKU", 1)));

        assertThat(stockOf(a)).isZero();
        assertThat(r.oversoldSkus()).containsExactly(a.getSku());
        assertThat(r.unknownSkus()).containsExactly("KHONG-CO-SKU");
        assertThat(jdbc.queryForMap("SELECT requested, deducted FROM stock_order_line WHERE external_order_id = ?", id))
                .containsEntry("requested", 5).containsEntry("deducted", 2);
        drain();
        assertThat(tiktok.stocks).containsExactly("item-" + a.getId() + "=0");
    }
}
