package com.omniai.sync;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.catalog.Product;
import com.omniai.catalog.ProductRequest;
import com.omniai.catalog.ProductService;
import com.omniai.sync.ProductReviewService.Outcome;
import com.omniai.sync.ProductReviewService.Reason;
import com.omniai.sync.ProductReviewService.ReviewUpdate;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** US-54 (T-54.3): trạng thái duyệt từ sàn về hub, lưu theo sản phẩm + kênh, bỏ event cũ, admin đọc được. */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.sync.max-attempts=4",
        "omniai.sync.retry-backoff=1ms", "omniai.tiktok.products.enabled=false",
        "omniai.channels.shopee.sync-enabled=false"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, ProductSyncIT.Connectors.class})
class ProductReviewIT {

    @Autowired
    ProductService productService;
    @Autowired
    ProductSyncService syncService;
    @Autowired
    ProductReviewService reviews;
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

    private Product create() {
        StringBuilder sku = new StringBuilder("REVW-");
        for (int i = 0; i < 3; i++) {
            sku.append((char) ('A' + random.nextInt(26)));
        }
        sku.append('-').append(10 + random.nextInt(90));
        Map<String, Long> prices = new LinkedHashMap<>(Map.of("WEB", 250_000L, "SHOPEE", 260_000L, "TIKTOK", 243_000L));
        Product p = productService.create(new ProductRequest(sku.toString(), "Serum duyệt", "CeraVe", "serum", "oily", "pores",
                "am,pm", "Serum mỏng nhẹ.", "Aqua, Niacinamide, Glycerin", 30, 12, prices, 10, null));
        created.add(p.getId());
        return p;
    }

    private static String externalId() {
        return Long.toString(1_700_000_000_000L + (long) (Math.random() * 1_000_000_000L));
    }

    private static Instant at(long seconds) {
        return Instant.ofEpochSecond(1_764_700_000L + seconds);
    }

    @Test
    void tiktokRejectionIsStoredWithReasonsAndOlderEventIsIgnored() throws Exception {
        Product p = create();
        String productId = externalId();
        syncService.link(p.getId(), "TIKTOK", productId + ":SKU-1"); // TikTok lưu <product_id>:<sku_id>

        Reason phone = new Reason("description", "Mô tả chứa số điện thoại", "Xoá số điện thoại khỏi mô tả");
        assertThat(reviews.apply(new ReviewUpdate("TIKTOK", productId, ReviewStatus.REJECTED, "FAILED",
                List.of(phone), at(20)))).isEqualTo(Outcome.SAVED);
        // Event AUDITING đến muộn (cũ hơn) không được đè kết quả FAILED.
        assertThat(reviews.apply(new ReviewUpdate("TIKTOK", productId, ReviewStatus.REVIEWING, "AUDITING",
                List.of(), at(10)))).isEqualTo(Outcome.STALE);

        List<ReviewView> views = reviews.ofProducts(List.of(p.getId()));
        assertThat(views).singleElement().satisfies(v -> {
            assertThat(v.channel()).isEqualTo("TIKTOK");
            assertThat(v.status()).isEqualTo(ReviewStatus.REJECTED);
            assertThat(v.channelStatus()).isEqualTo("FAILED");
            assertThat(v.reasons()).containsExactly(phone);
            assertThat(v.channelUpdatedAt()).isEqualTo(at(20));
        });

        // Sửa xong, sàn duyệt lại: trạng thái mới thay hẳn, lý do cũ mất.
        assertThat(reviews.apply(new ReviewUpdate("TIKTOK", productId, ReviewStatus.APPROVED, "APPROVED",
                List.of(), at(30)))).isEqualTo(Outcome.SAVED);
        assertThat(reviews.ofProducts(List.of(p.getId()))).singleElement().satisfies(v -> {
            assertThat(v.status()).isEqualTo(ReviewStatus.APPROVED);
            assertThat(v.reasons()).isEmpty();
        });
    }

    @Test
    void eachChannelHasItsOwnRowAndAdminCanReadThem() throws Exception {
        Product p = create();
        String tiktokId = externalId();
        String itemId = externalId();
        syncService.link(p.getId(), "TIKTOK", tiktokId + ":SKU-1");
        syncService.link(p.getId(), "SHOPEE", itemId);

        reviews.apply(new ReviewUpdate("TIKTOK", tiktokId, ReviewStatus.APPROVED, "APPROVED", List.of(), at(5)));
        reviews.apply(new ReviewUpdate("SHOPEE", itemId, ReviewStatus.BANNED, "BANNED",
                List.of(new Reason("PROHIBITED", "Từ ngữ y khoa: \"điều trị\"", "Bỏ từ \"điều trị\"")), at(6)));

        mvc.perform(get("/api/admin/sync/reviews/by-ids").param("ids", p.getId().toString())
                        .with(httpBasic("admin", "admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.channel == 'SHOPEE')].status").value("BANNED"))
                .andExpect(jsonPath("$[?(@.channel == 'SHOPEE')].reasons[0].reason").value("Từ ngữ y khoa: \"điều trị\""))
                .andExpect(jsonPath("$[?(@.channel == 'TIKTOK')].status").value("APPROVED"));

        mvc.perform(get("/api/admin/sync/reviews/by-ids").param("ids", p.getId().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownProductIsIgnored() {
        Product p = create();
        syncService.link(p.getId(), "SHOPEE", externalId());

        // Đúng số nhưng khác kênh, hoặc mã chưa liên kết: không ghi gì.
        assertThat(reviews.apply(new ReviewUpdate("SHOPEE", externalId(), ReviewStatus.BANNED, "BANNED",
                List.of(), at(1)))).isEqualTo(Outcome.UNKNOWN_PRODUCT);
        assertThat(reviews.ofProducts(List.of(p.getId()))).isEmpty();
    }

    @Test
    void longReasonsAreCut() {
        Product p = create();
        String itemId = externalId();
        syncService.link(p.getId(), "SHOPEE", itemId);
        List<Reason> many = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            many.add(new Reason("x", "a".repeat(5_000), null));
        }
        reviews.apply(new ReviewUpdate("SHOPEE", itemId, ReviewStatus.BANNED, "BANNED", many, at(1)));

        assertThat(reviews.ofProducts(List.of(p.getId()))).singleElement().satisfies(v -> {
            assertThat(v.reasons()).hasSize(ProductReviewService.MAX_REASONS);
            assertThat(v.reasons().get(0).reason()).hasSize(ProductReviewService.MAX_TEXT);
        });
    }
}
