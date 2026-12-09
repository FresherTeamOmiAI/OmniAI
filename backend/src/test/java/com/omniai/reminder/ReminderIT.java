package com.omniai.reminder;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.shopee.ShopeeSender;
import com.omniai.channel.tiktok.TiktokSender;
import com.omniai.customer.ConsentLog;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.TokenService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Nhắc mua lại & hạn dùng (T-39.2, US-39, decisions #96): chỉ khách đã bật mới có nhắc, nhắc tính từ đơn mọi kênh đã
 * liên kết, chỉ đọc qua /api/me/reminders (web), không gửi gì ra kênh sàn. Sản phẩm thử được đặt tạm thành sữa rửa
 * mặt 150 ml, PAO 12 tháng: dùng hết sau 75 ngày, nhắc hiện từ ngày 68. Mỗi test rollback.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@Transactional
class ReminderIT {

    private static final String SHOPEE_BUYER = "shopee-buyer-39201";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    CustomerRepository customers;

    @Autowired
    TokenService tokens;

    @Autowired
    ConsentLog consentLog;

    @Autowired
    ReminderJob job;

    @Autowired
    EntityManager em;

    @MockitoBean
    BrainClient brainClient;

    @MockitoSpyBean
    ShopeeSender shopeeSender;

    @MockitoSpyBean
    TiktokSender tiktokSender;

    private final Instant now = Instant.now();
    private long lan;
    private long productId;

    @BeforeEach
    void setUp() {
        lan = customer("reminder-lan@example.com");
        productId = jdbc.queryForObject("SELECT id FROM product WHERE sku = 'CERA-CLE-01'", Long.class);
        jdbc.update("UPDATE product SET category = 'cleanser', size_ml = 150, pao_months = 12 WHERE id = ?", productId);
    }

    @Test
    void nothingIsComputedBeforeTheCustomerOptsIn() throws Exception {
        order("WEB", null, null, lan, 70);
        mvc.perform(get("/api/me/reminders").header("Authorization", bearer(lan)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.items", hasSize(0)));
        assertThat(job.runOnce()).isZero();
        assertThat(count(lan)).isZero();
    }

    @Test
    void optInComputesDueRemindersFromWebAndLinkedMarketplaceOrders() throws Exception {
        long web = order("WEB", null, null, lan, 70);
        identity("SHOPEE", SHOPEE_BUYER, lan);
        long shopee = order("SHOPEE", "SP-39201", SHOPEE_BUYER, null, 72);
        order("WEB", null, null, lan, 10); // còn 65 ngày mới hết: đã ghi nhắc nhưng chưa hiện

        mvc.perform(put("/api/me/reminders/consent").header("Authorization", bearer(lan))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].orderId").value(shopee))
                .andExpect(jsonPath("$.items[0].channel").value("SHOPEE"))
                .andExpect(jsonPath("$.items[0].kind").value("REPURCHASE"))
                .andExpect(jsonPath("$.items[0].sku").value("CERA-CLE-01"))
                .andExpect(jsonPath("$.items[1].orderId").value(web))
                .andExpect(jsonPath("$.items[1].channel").value("WEB"));
        assertThat(count(lan)).isEqualTo(3);
        assertThat(consentLog.history(lan)).extracting(ConsentLog.Entry::type, ConsentLog.Entry::action)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(ConsentLog.Type.REMINDER, ConsentLog.Action.GRANTED));

        // Bật lần nữa / job chạy lại: không nhân đôi, không ghi log thêm
        mvc.perform(put("/api/me/reminders/consent").header("Authorization", bearer(lan))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        assertThat(job.runOnce()).isZero();
        assertThat(count(lan)).isEqualTo(3);
        assertThat(consentLog.history(lan)).hasSize(1);
    }

    @Test
    void optOutDeletesRemindersAndLogsWithdrawal() throws Exception {
        order("WEB", null, null, lan, 70);
        enable(lan);
        assertThat(count(lan)).isEqualTo(1);

        mvc.perform(put("/api/me/reminders/consent").header("Authorization", bearer(lan))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.items", hasSize(0)));
        assertThat(count(lan)).isZero();
        assertThat(consentLog.history(lan)).extracting(ConsentLog.Entry::action)
                .containsExactly(ConsentLog.Action.GRANTED, ConsentLog.Action.WITHDRAWN);
        assertThat(job.runOnce()).isZero();
    }

    @Test
    void dismissHidesOnlyThatReminderAndOnlyForItsOwner() throws Exception {
        order("WEB", null, null, lan, 70);
        enable(lan);
        long id = jdbc.queryForObject("SELECT id FROM purchase_reminder WHERE customer_id = ?", Long.class, lan);
        long minh = customer("reminder-minh@example.com");

        mvc.perform(post("/api/me/reminders/{id}/dismiss", id).header("Authorization", bearer(minh)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("reminder_not_found"));
        mvc.perform(post("/api/me/reminders/{id}/dismiss", id).header("Authorization", bearer(lan)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/me/reminders").header("Authorization", bearer(lan)))
                .andExpect(jsonPath("$.items", hasSize(0)));
        // Bỏ qua rồi thì job không tạo lại
        assertThat(job.runOnce()).isZero();
        assertThat(count(lan)).isEqualTo(1);
    }

    @Test
    void unlinkedOrCancelledOrdersLoseTheirReminders() throws Exception {
        identity("SHOPEE", SHOPEE_BUYER, lan);
        order("SHOPEE", "SP-39202", SHOPEE_BUYER, null, 70);
        long web = order("WEB", null, null, lan, 70);
        enable(lan);
        assertThat(count(lan)).isEqualTo(2);

        jdbc.update("UPDATE channel_identity SET customer_id = NULL WHERE channel = 'SHOPEE' AND external_id = ?",
                SHOPEE_BUYER);
        jdbc.update("UPDATE customer_order SET status = 'CANCELLED' WHERE id = ?", web);
        em.clear(); // đơn đã nạp qua JPA ở lượt trước
        mvc.perform(get("/api/me/reminders").header("Authorization", bearer(lan)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        assertThat(count(lan)).isZero();
    }

    @Test
    void dailyJobOnlyTouchesOptedInCustomersAndSendsNothingToChannels() throws Exception {
        long minh = customer("reminder-minh@example.com");
        order("WEB", null, null, lan, 70);
        order("WEB", null, null, minh, 70);
        jdbc.update("UPDATE customer SET reminder_consent_at = now() WHERE id = ?", lan);

        assertThat(job.runOnce()).isEqualTo(1);
        assertThat(count(lan)).isEqualTo(1);
        assertThat(count(minh)).isZero();
        // AC "không gửi trên kênh sàn": job và API nhắc không gọi sender nào của sàn
        mvc.perform(get("/api/me/reminders").header("Authorization", bearer(lan)))
                .andExpect(jsonPath("$.items", hasSize(1)));
        verifyNoInteractions(shopeeSender, tiktokSender);
    }

    @Test
    void reminderPackageHasNoPathToAnyChannel() throws IOException {
        // Chốt cấu trúc: package reminder không import gì của channel (sender, adapter, connector sàn)
        Path dir = Path.of("src/main/java/com/omniai/reminder");
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> java = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(java).isNotEmpty();
            for (Path p : java) {
                assertThat(Files.readString(p)).as(p.toString()).doesNotContain("import com.omniai.channel");
            }
        }
    }

    @Test
    void remindersNeedABuyerLogin() throws Exception {
        mvc.perform(get("/api/me/reminders")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/me/reminders/consent").header("Authorization", bearer(lan))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    private void enable(long customerId) throws Exception {
        mvc.perform(put("/api/me/reminders/consent").header("Authorization", bearer(customerId))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
    }

    private int count(long customerId) {
        return jdbc.queryForObject("SELECT count(*) FROM purchase_reminder WHERE customer_id = ?", Integer.class,
                customerId);
    }

    private String bearer(long id) {
        return "Bearer " + tokens.issue(customers.findById(id).orElseThrow()).token();
    }

    private long customer(String email) {
        Customer c = new Customer();
        c.setEmail(email);
        return customers.saveAndFlush(c).getId();
    }

    private void identity(String channel, String externalId, Long customerId) {
        jdbc.update("INSERT INTO channel_identity (customer_id, channel, external_id, created_at) VALUES (?, ?, ?, ?)",
                customerId, channel, externalId, Timestamp.from(now));
    }

    private long order(String channel, String externalOrderId, String buyer, Long customerId, int daysAgo) {
        long id = jdbc.queryForObject("""
                INSERT INTO customer_order (channel_code, external_order_id, buyer_external_id, customer_id, status,
                                            total_amount, created_at)
                VALUES (?, ?, ?, ?, 'DEMO', 150000, ?) RETURNING id""", Long.class,
                channel, externalOrderId, buyer, customerId, Timestamp.from(now.minus(Duration.ofDays(daysAgo))));
        jdbc.update("""
                INSERT INTO customer_order_item (order_id, line_no, product_id, sku, product_name, unit_price, quantity, line_total)
                VALUES (?, 1, ?, 'CERA-CLE-01', 'Sữa rửa mặt CeraVe', 150000, 1, 150000)""", id, productId);
        return id;
    }
}
