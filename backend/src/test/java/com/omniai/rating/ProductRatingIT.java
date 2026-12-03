package com.omniai.rating;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRequest;
import com.omniai.catalog.ProductService;
import com.omniai.rating.RatingSource.RatingItem;
import com.omniai.rating.RatingSource.RatingPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** US-55 (T-55.3): đánh giá từ sàn về hub, lưu theo sản phẩm + kênh, không trùng, admin xem theo sản phẩm. */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.rating.enabled=false",
        "omniai.tiktok.products.enabled=false", "omniai.channels.shopee.sync-enabled=false",
        "omniai.rating.page-size=2", "omniai.rating.max-pages=5"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ProductRatingIT {

    @Autowired
    ProductService productService;
    @Autowired
    ProductRatingService ratings;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @MockitoBean
    BrainClient brainClient;

    private final List<Long> created = new ArrayList<>();
    private final Random random = new Random();

    @AfterEach
    void cleanUp() {
        created.forEach(id -> jdbc.update("DELETE FROM product WHERE id = ?", id));
        created.clear();
    }

    // ---------- chống trùng, mốc đọc ----------

    @Test
    void readingTwiceStoresEachReviewOnce() {
        Product p = create();
        String itemId = externalId();
        link(p.getId(), "SHOPEE", itemId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId, review("c1", 5, at(30)), review("c2", 4, at(20)), review("c3", 2, at(10)));

        assertThat(ratings.sync(shopee).saved()).isEqualTo(3);
        assertThat(shopee.calls).isEqualTo(2); // page-size 2: 2 trang

        assertThat(ratings.sync(shopee).saved()).isZero();
        assertThat(count(p)).isEqualTo(3);
    }

    @Test
    void stopsAtTheNewestStoredReview() {
        Product p = create();
        String itemId = externalId();
        link(p.getId(), "SHOPEE", itemId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId, review("c3", 3, at(30)), review("c2", 4, at(20)), review("c1", 5, at(10)),
                review("c0", 5, at(5)));
        ratings.sync(shopee);

        // 1 đánh giá mới ở đầu (5 đánh giá = 3 trang): trang 2 gặp đánh giá cũ hơn mốc nên không xin trang 3.
        shopee.reviews(itemId, review("c4", 1, at(40)), review("c3", 3, at(30)), review("c2", 4, at(20)),
                review("c1", 5, at(10)), review("c0", 5, at(5)));
        shopee.calls = 0;
        assertThat(ratings.sync(shopee).saved()).isEqualTo(1);
        assertThat(shopee.calls).isEqualTo(2);
        assertThat(count(p)).isEqualTo(5);
    }

    @Test
    void twoReviewsInTheSameSecondAreBothKept() {
        Product p = create();
        String itemId = externalId();
        link(p.getId(), "SHOPEE", itemId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId, review("a", 5, at(10)));
        ratings.sync(shopee);
        // Đánh giá khác đến cùng giây với mốc: vẫn lưu.
        shopee.reviews(itemId, review("b", 4, at(10)), review("a", 5, at(10)));
        assertThat(ratings.sync(shopee).saved()).isEqualTo(1);
        assertThat(count(p)).isEqualTo(2);
    }

    // ---------- gắn đúng sản phẩm ----------

    @Test
    void tiktokReviewGoesToTheMatchingSkuOrToEverySkuWhenUnknown() {
        Product a = create();
        Product b = create();
        String productId = externalId();
        link(a.getId(), "TIKTOK", productId + ":SKU-A");
        link(b.getId(), "TIKTOK", productId + ":SKU-B");
        FakeSource tiktok = new FakeSource("TIKTOK");
        tiktok.reviews(productId,
                new RatingItem("r1", "SKU-A", "o1", 5, "Dùng thích", "Lan Nguyễn", at(3)),
                new RatingItem("r2", null, "o2", 4, "Ổn", "huy", at(2)),
                new RatingItem("r3", "SKU-LẠ", "o3", 3, null, null, at(1)));

        assertThat(ratings.sync(tiktok).saved()).isEqualTo(3);
        assertThat(ids(a)).containsExactlyInAnyOrder("r1", "r2", "r3");
        assertThat(ids(b)).containsExactlyInAnyOrder("r2", "r3");
    }

    @Test
    void invalidReviewsAreSkippedContentCutAndNameMasked() {
        Product p = create();
        String itemId = externalId();
        link(p.getId(), "SHOPEE", itemId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId,
                new RatingItem("ok", null, "SN1", 5, "x".repeat(3_000), "Nguyễn Thị Lan", at(5)),
                new RatingItem("zero", null, null, 0, "?", "a", at(4)),
                new RatingItem("six", null, null, 6, "?", "a", at(3)),
                new RatingItem(" ", null, null, 4, "?", "a", at(2)),
                new RatingItem("notime", null, null, 4, "?", "a", null));

        assertThat(ratings.sync(shopee).saved()).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT external_review_id, length(content) AS len, buyer_name, external_order_id FROM product_rating"
                        + " WHERE product_id = ?", p.getId());
        assertThat(row.get("external_review_id")).isEqualTo("ok");
        assertThat(row.get("len")).isEqualTo(ProductRatingService.MAX_CONTENT);
        assertThat(row.get("buyer_name")).isEqualTo("N***");
        assertThat(row.get("external_order_id")).isEqualTo("SN1");
    }

    @Test
    void oneFailingProductDoesNotStopOthers() {
        Product ok = create();
        Product broken = create();
        String okId = externalId();
        String brokenId = externalId();
        link(ok.getId(), "SHOPEE", okId);
        link(broken.getId(), "SHOPEE", brokenId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(okId, review("fine", 5, at(1)));
        shopee.failing.add(brokenId);

        ProductRatingService.SyncResult result = ratings.sync(shopee);
        assertThat(result.saved()).isEqualTo(1);
        assertThat(result.failedProducts()).isEqualTo(1);
        assertThat(count(ok)).isEqualTo(1);
    }

    @Test
    void deletingTheProductDeletesItsRatings() {
        Product p = create();
        String itemId = externalId();
        link(p.getId(), "SHOPEE", itemId);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId, review("c1", 5, at(1)));
        ratings.sync(shopee);

        jdbc.update("DELETE FROM product WHERE id = ?", p.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_rating WHERE external_product_id = ?",
                Integer.class, itemId)).isZero();
    }

    // ---------- API admin ----------

    @Test
    void adminSeesRatingsOfOneProductNewestFirstWithAveragePerChannel() throws Exception {
        Product p = create();
        Product other = create();
        String itemId = externalId();
        String productId = externalId();
        String otherItem = externalId();
        link(p.getId(), "SHOPEE", itemId);
        link(p.getId(), "TIKTOK", productId + ":SKU-1");
        link(other.getId(), "SHOPEE", otherItem);
        FakeSource shopee = new FakeSource("SHOPEE");
        shopee.reviews(itemId, review("s2", 4, at(20)), review("s1", 5, at(10)));
        shopee.reviews(otherItem, review("x1", 1, at(50)));
        FakeSource tiktok = new FakeSource("TIKTOK");
        tiktok.reviews(productId, new RatingItem("t1", "SKU-1", "o", 2, "Hơi khô", "Mai", at(30)));
        ratings.sync(shopee);
        ratings.sync(tiktok);

        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratings.total").value(3))
                .andExpect(jsonPath("$.ratings.items[0].channel").value("TIKTOK"))
                .andExpect(jsonPath("$.ratings.items[0].content").value("Hơi khô"))
                .andExpect(jsonPath("$.ratings.items[0].buyerName").value("M***"))
                .andExpect(jsonPath("$.ratings.items[1].rating").value(4))
                .andExpect(jsonPath("$.ratings.items[2].rating").value(5))
                .andExpect(jsonPath("$.summary.length()").value(2))
                .andExpect(jsonPath("$.summary[0].channel").value("SHOPEE"))
                .andExpect(jsonPath("$.summary[0].count").value(2))
                .andExpect(jsonPath("$.summary[0].average").value(4.5))
                .andExpect(jsonPath("$.summary[1].channel").value("TIKTOK"))
                .andExpect(jsonPath("$.summary[1].average").value(2.0));

        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).param("channel", "shopee")
                        .param("size", "1").with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratings.total").value(2))
                .andExpect(jsonPath("$.ratings.items.length()").value(1))
                .andExpect(jsonPath("$.ratings.items[0].channel").value("SHOPEE"))
                .andExpect(jsonPath("$.summary.length()").value(2));
    }

    @Test
    void adminApiValidatesInputAndNeedsAuth() throws Exception {
        Product p = create();
        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratings.total").value(0))
                .andExpect(jsonPath("$.summary.length()").value(0));
        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).param("channel", "LAZADA")
                .with(httpBasic("admin", "admin"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).param("size", "101")
                .with(httpBasic("admin", "admin"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/products/{id}/ratings", p.getId()).param("page", "-1")
                .with(httpBasic("admin", "admin"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/products/{id}/ratings", Long.MAX_VALUE).with(httpBasic("admin", "admin")))
                .andExpect(status().isNotFound());
    }

    // ---------- tiện ích ----------

    /** Sàn giả: mỗi sản phẩm 1 danh sách đánh giá mới trước, chia trang theo pageSize, token là vị trí bắt đầu. */
    static class FakeSource implements RatingSource {
        final String channel;
        final Map<String, List<RatingItem>> byProduct = new HashMap<>();
        final List<String> failing = new ArrayList<>();
        int calls;

        FakeSource(String channel) {
            this.channel = channel;
        }

        void reviews(String externalProductId, RatingItem... items) {
            byProduct.put(externalProductId, List.of(items));
        }

        @Override
        public String channel() {
            return channel;
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public RatingPage fetch(String externalProductId, String pageToken, int pageSize) {
            if (!byProduct.containsKey(externalProductId) && !failing.contains(externalProductId)) {
                return new RatingPage(List.of(), null); // sản phẩm của test khác trong cùng DB
            }
            calls++;
            if (failing.contains(externalProductId)) {
                throw new IllegalStateException("sàn sập");
            }
            List<RatingItem> all = byProduct.getOrDefault(externalProductId, List.of());
            int from = pageToken == null ? 0 : Integer.parseInt(pageToken);
            int to = Math.min(all.size(), from + pageSize);
            return new RatingPage(all.subList(from, to), to < all.size() ? Integer.toString(to) : null);
        }
    }

    private static RatingItem review(String id, int rating, Instant at) {
        return new RatingItem(id, null, "SN-" + id, rating, "Đánh giá " + id, "Khách " + id, at);
    }

    /** Như sản phẩm đã đẩy lên sàn: dòng product_channel_sync có mã sản phẩm phía sàn. */
    private void link(Long productId, String channel, String externalId) {
        jdbc.update("""
                INSERT INTO product_channel_sync (product_id, channel_code, aspect, status, content_hash, synced_hash,
                                                  external_id, next_attempt_at, updated_at)
                VALUES (?, ?, 'PRODUCT', 'SYNCED', 'test', 'test', ?, now(), now())
                ON CONFLICT (product_id, channel_code, aspect) DO UPDATE SET external_id = EXCLUDED.external_id
                """, productId, channel, externalId);
    }

    private int count(Product p) {
        return jdbc.queryForObject("SELECT count(*) FROM product_rating WHERE product_id = ?", Integer.class, p.getId());
    }

    private List<String> ids(Product p) {
        return jdbc.queryForList("SELECT external_review_id FROM product_rating WHERE product_id = ?", String.class,
                p.getId());
    }

    private Product create() {
        StringBuilder sku = new StringBuilder("RATE-");
        for (int i = 0; i < 3; i++) {
            sku.append((char) ('A' + random.nextInt(26)));
        }
        sku.append('-').append(10 + random.nextInt(90));
        Map<String, Long> prices = new LinkedHashMap<>(Map.of("WEB", 250_000L, "SHOPEE", 260_000L, "TIKTOK", 243_000L));
        Product p = productService.create(new ProductRequest(sku.toString(), "Kem đánh giá", "CeraVe", "moisturizer",
                "dry", "barrier", "am,pm", "Kem dưỡng.", "Aqua, Glycerin", 50, 12, prices, 10, null));
        created.add(p.getId());
        return p;
    }

    private static String externalId() {
        return Long.toString(1_700_000_000_000L + (long) (Math.random() * 1_000_000_000L));
    }

    private static Instant at(long seconds) {
        return Instant.ofEpochSecond(1_764_700_000L + seconds);
    }
}
