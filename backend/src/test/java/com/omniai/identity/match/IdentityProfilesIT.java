package com.omniai.identity.match;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.common.ChannelType;
import com.omniai.order.MarketplaceOrder;
import com.omniai.order.MarketplaceOrder.Recipient;
import com.omniai.order.MarketplaceOrderService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T-37.3: hồ sơ danh tính dựng từ DB cho khách web và người mua sàn. Đơn sàn đi qua {@link MarketplaceOrderService}
 * thật (cùng đường với webhook / push) để kiểm luôn việc lưu người nhận (V33).
 */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.rating.enabled=false"})
@Import(TestcontainersConfig.class)
@Transactional
class IdentityProfilesIT {

    @Autowired
    IdentityProfiles profiles;
    @Autowired
    MarketplaceOrderService orders;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EntityManager em;
    @MockitoBean
    BrainClient brainClient;

    private String buyer;
    private String tag;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        buyer = "tt-" + tag;
    }

    private void tiktokOrder(String id, String status, long created, long updated, Recipient recipient, String... skus) {
        List<MarketplaceOrder.Line> lines = java.util.Arrays.stream(skus)
                .map(s -> new MarketplaceOrder.Line(s, "Sản phẩm " + s, 200_000, 1)).toList();
        orders.save(new MarketplaceOrder("TIKTOK", id + "-" + tag, buyer, status, 200_000L * skus.length,
                Instant.ofEpochSecond(created), Instant.ofEpochSecond(updated), lines, recipient));
        em.flush(); // ngoài test mỗi lần lưu là 1 transaction; ở đây phải đẩy xuống DB trước khi đọc bằng SQL
    }

    private long webCustomer(String email, String name, String phone, String... skus) {
        long id = jdbc.queryForObject("INSERT INTO customer (email, display_name, phone, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class, email, name, phone);
        long order = jdbc.queryForObject("INSERT INTO customer_order (channel_code, customer_id, status, total_amount) "
                + "VALUES ('WEB', ?, 'DEMO', 100000) RETURNING id", Long.class, id);
        int line = 1;
        for (String sku : skus) {
            jdbc.update("INSERT INTO customer_order_item (order_id, line_no, product_id, sku, product_name, unit_price, "
                    + "quantity, line_total) VALUES (?, ?, (SELECT id FROM product WHERE sku = ?), ?, 'x', 100000, 1, 100000)",
                    order, line++, sku, sku);
        }
        return id;
    }

    @Test
    void buyerProfileTakesLatestRecipientFieldsAndAllSkus() {
        // Đơn cũ ở Hà Nội; đơn UNPAID chưa có người nhận; đơn mới ở TP.HCM nhưng sàn không trả tên
        tiktokOrder("A", "COMPLETED", 100, 100,
                Recipient.of("Nguyễn Thị Lan", "(+84)9***-**456", null, null, "Phường Dịch Vọng, Quận Cầu Giấy, Hà Nội"),
                "CERA-CLE-01");
        tiktokOrder("B", "UNPAID", 200, 200, null, "KHONG-CO-01");
        tiktokOrder("C", "AWAITING_SHIPMENT", 300, 300,
                Recipient.of(null, "(+84)9***-**456", null, null, "Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh"),
                "CERA-CLE-01", "CERA-MOI-01");

        IdentityProfile p = profiles.marketplaceBuyer(ChannelType.TIKTOK, buyer).orElseThrow();

        assertThat(p.channel()).isEqualTo(ChannelType.TIKTOK);
        assertThat(p.name()).isEqualTo("Nguyễn Thị Lan"); // đơn mới không có tên: lấy của đơn trước
        assertThat(p.phone()).isEqualTo("*******456");
        assertThat(p.province()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(p.district()).isEqualTo("Quận 1");
        assertThat(p.email()).isNull();
        assertThat(p.skus()).containsExactlyInAnyOrder("CERA-CLE-01", "CERA-MOI-01", "KHONG-CO-01");
        // Không lưu số nhà / đường: chỉ 4 cột người nhận
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_order WHERE buyer_external_id = ? "
                + "AND recipient_province = 'Hà Nội' AND recipient_district = 'Quận Cầu Giấy'", Integer.class, buyer)).isEqualTo(1);
    }

    @Test
    void recipientArrivingLaterIsStoredEvenWhenStatusDoesNotChange() {
        tiktokOrder("D", "AWAITING_SHIPMENT", 100, 100, null, "CERA-CLE-01");
        assertThat(profiles.marketplaceBuyer(ChannelType.TIKTOK, buyer).orElseThrow().phone()).isNull();

        tiktokOrder("D", "AWAITING_SHIPMENT", 100, 110, Recipient.of("Lan", "0912345456", null, null, "Quận 1, TP. Hồ Chí Minh"),
                "CERA-CLE-01");
        IdentityProfile p = profiles.marketplaceBuyer(ChannelType.TIKTOK, buyer).orElseThrow();
        assertThat(p.phone()).isEqualTo("*******456");
        assertThat(p.district()).isEqualTo("Quận 1");

        // Webhook cũ hơn (STALE) không ghi đè người nhận
        tiktokOrder("D", "AWAITING_SHIPMENT", 100, 105, Recipient.of("Người khác", null, "Hà Nội", null, null), "CERA-CLE-01");
        assertThat(profiles.marketplaceBuyer(ChannelType.TIKTOK, buyer).orElseThrow().name()).isEqualTo("Lan");
    }

    @Test
    void webProfileHasCustomerFieldsAndWebOrderSkusOnly() {
        long id = webCustomer("lan-" + tag + "@example.com", "Lan Nguyễn", "0912345456", "CERA-CLE-01", "CERA-MOI-01");
        // Đơn sàn của chính người đó không vào hồ sơ web
        tiktokOrder("E", "COMPLETED", 100, 100, null, "KHONG-CO-02");

        IdentityProfile p = profiles.webCustomer(id).orElseThrow();

        assertThat(p).isEqualTo(new IdentityProfile(ChannelType.WEB, "Lan Nguyễn", "0912345456",
                "lan-" + tag + "@example.com", null, null, java.util.Set.of("CERA-CLE-01", "CERA-MOI-01")));
    }

    @Test
    void sameBuyerAcrossChannelsScoresHigherThanAStranger() {
        long id = webCustomer("lan2-" + tag + "@example.com", "Nguyễn Thị Lan", "0912345456", "CERA-CLE-01", "CERA-MOI-01");
        tiktokOrder("F", "COMPLETED", 100, 100,
                Recipient.of("Nguyen Thi Lan", "(+84)9***-**456", null, null, "Quận 1, TP. Hồ Chí Minh"),
                "CERA-CLE-01", "CERA-MOI-01");
        String self = buyer;
        buyer = "tt-other-" + tag;
        tiktokOrder("G", "COMPLETED", 100, 100,
                Recipient.of("Trần Văn Hùng", "(+84)9***-**781", null, null, "Quận Hải Châu, Đà Nẵng"), "KHONG-CO-03");

        IdentitySimilarity similarity = new IdentitySimilarity();
        IdentityProfile web = profiles.webCustomer(id).orElseThrow();
        IdentitySimilarity.Match same = similarity.compare(web,
                profiles.marketplaceBuyer(ChannelType.TIKTOK, self).orElseThrow());
        IdentitySimilarity.Match stranger = similarity.compare(web,
                profiles.marketplaceBuyer(ChannelType.TIKTOK, buyer).orElseThrow());

        assertThat(same.evidence()).extracting(IdentitySimilarity.Evidence::code).contains("PHONE_TAIL_SAME");
        assertThat(same.score()).isGreaterThan(stranger.score());
        assertThat(stranger.suggest()).isFalse();
    }

    @Test
    void unknownOrInvalidInputs() {
        assertThat(profiles.marketplaceBuyer(ChannelType.SHOPEE, "khong-co-" + tag)).isEmpty();
        assertThat(profiles.marketplaceBuyer(ChannelType.SHOPEE, " ")).isEmpty();
        assertThat(profiles.webCustomer(-1)).isEmpty();
        assertThatThrownBy(() -> profiles.marketplaceBuyer(ChannelType.WEB, "1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
