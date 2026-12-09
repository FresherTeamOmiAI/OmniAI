package com.omniai.privacy;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-30 (T-30.1): xem, tải về, tách liên kết, xoá dữ liệu cá nhân. Khách Lan có: danh tính WEB + SHOPEE đã liên kết,
 * hội thoại web và Shopee, đơn web và đơn Shopee, hồ sơ da, mã OTP, lần gõ mã sai. Khách Mai là người khác, dữ liệu
 * của Mai không được đụng tới.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@Transactional
class PersonalDataApiTest {

    private static final String BUYER = "shopee-buyer-777";

    @Autowired
    MockMvc mvc;
    @Autowired
    CustomerRepository customers;
    @Autowired
    TokenService tokens;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EntityManager em;
    @MockitoBean
    BrainClient brainClient;

    private Customer lan;
    private Customer mai;
    private String lanBearer;
    private long shopeeIdentity;
    private long webIdentity;
    private long maiIdentity;

    @BeforeEach
    void setUp() throws Exception {
        lan = newCustomer("privacy-lan@example.com");
        mai = newCustomer("privacy-mai@example.com");
        lanBearer = "Bearer " + tokens.issue(lan).token();

        webIdentity = identity(lan, "WEB", lan.getId().toString(), "OTP");
        shopeeIdentity = identity(lan, "SHOPEE", BUYER, "LINK_CODE");
        maiIdentity = identity(mai, "WEB", mai.getId().toString(), "OTP");

        conversation("WEB", "web:c" + lan.getId(), "c" + lan.getId(), lan.getId(), "Da dầu dùng gì?", "Bạn thử gel rửa mặt.");
        conversation("SHOPEE", "shopee:" + BUYER, BUYER, null, "Còn hàng không?", "Còn ạ.");
        conversation("WEB", "web:c" + mai.getId(), "c" + mai.getId(), mai.getId(), "Chào shop", "Chào bạn.");

        long product = jdbc.queryForObject("SELECT min(id) FROM product", Long.class);
        order("WEB", null, lan.getId(), null, product);
        order("SHOPEE", "SPX-PRIV-1", null, BUYER, product);
        jdbc.update("UPDATE customer_order SET recipient_name = 'Lan Nguyễn', recipient_phone = '*******456', "
                + "recipient_province = 'TP. Hồ Chí Minh', recipient_district = 'Quận 1' WHERE external_order_id = 'SPX-PRIV-1'");
        order("WEB", null, mai.getId(), null, product);

        mvc.perform(put("/api/me/profile").header("Authorization", lanBearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"skinType\":\"oily\",\"allergies\":[\"cồn\"],\"consent\":true}"))
                .andExpect(status().isOk());
        jdbc.update("INSERT INTO otp_challenge (email, code_hash, created_at, expires_at) VALUES (?, 'x', now(), now())",
                lan.getEmail());
        jdbc.update("INSERT INTO link_code_attempt (channel, external_id, attempted_at) VALUES ('SHOPEE', ?, now())", BUYER);
    }

    // ---------- helper ----------

    private Customer newCustomer(String email) {
        Customer c = new Customer();
        c.setEmail(email);
        return customers.saveAndFlush(c);
    }

    private long identity(Customer c, String channel, String externalId, String linkedBy) {
        return jdbc.queryForObject("INSERT INTO channel_identity (customer_id, channel, external_id, linked_by, confidence, "
                + "consent_at, created_at) VALUES (?, ?, ?, ?, 1.0, now(), now()) RETURNING id", Long.class,
                c.getId(), channel, externalId, linkedBy);
    }

    private void conversation(String channel, String externalId, String user, Long customerId, String in, String out) {
        long id = jdbc.queryForObject("INSERT INTO conversation (channel, external_id, channel_user_id, customer_id, "
                + "started_at, last_message_at, message_count) VALUES (?, ?, ?, ?, now(), now(), 2) RETURNING id",
                Long.class, channel, externalId, user, customerId);
        jdbc.update("INSERT INTO conversation_message (conversation_id, direction, message_id, text, created_at) "
                + "VALUES (?, 'IN', 'm1', ?, now()), (?, 'OUT', 'm1', ?, now())", id, in, id, out);
    }

    private void order(String channel, String externalOrderId, Long customerId, String buyer, long product) {
        long id = jdbc.queryForObject("INSERT INTO customer_order (channel_code, external_order_id, customer_id, "
                + "buyer_external_id, status, total_amount) VALUES (?, ?, ?, ?, 'DEMO', 200000) RETURNING id",
                Long.class, channel, externalOrderId, customerId, buyer);
        jdbc.update("INSERT INTO customer_order_item (order_id, line_no, product_id, sku, product_name, unit_price, "
                + "quantity, line_total) VALUES (?, 1, ?, 'SKU-X', 'Gel rửa mặt', 100000, 2, 200000)", id, product);
    }

    private int count(String sql, Object... args) {
        em.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private ResultActions erase(String email) throws Exception {
        return mvc.perform(post("/api/me/data/erase").header("Authorization", lanBearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"confirmEmail\":\"" + email + "\"}"));
    }

    @Test
    void malformedEraseBodyKeepsPrivacyMessageBeforeGlobalHandler() throws Exception {
        // T-57.1: PrivacyExceptionHandler có @Order cao hơn ApiExceptionHandler nên vẫn trả câu riêng của API này.
        mvc.perform(post("/api/me/data/erase").header("Authorization", lanBearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{khong phai json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Yêu cầu không hợp lệ"))
                .andExpect(jsonPath("$.detail").value("Cần gõ lại email tài khoản để xác nhận"));
    }

    // ---------- xem, tải về ----------

    @Test
    void overviewShowsOnlyOwnDataAndConsentLog() throws Exception {
        mvc.perform(get("/api/me/data").header("Authorization", lanBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.email").value(lan.getEmail()))
                .andExpect(jsonPath("$.identities.length()").value(2))
                .andExpect(jsonPath("$.identities[0].channel").value("WEB"))
                .andExpect(jsonPath("$.identities[0].unlinkable").value(false))
                .andExpect(jsonPath("$.identities[1].unlinkable").value(true))
                .andExpect(jsonPath("$.hasSkinProfile").value(true))
                .andExpect(jsonPath("$.conversations").value(2))
                .andExpect(jsonPath("$.messages").value(4))
                .andExpect(jsonPath("$.orders").value(2))
                // hồ sơ da vừa khai có consent: ghi log GRANTED HEALTH_DATA
                .andExpect(jsonPath("$.consents[?(@.type == 'HEALTH_DATA' && @.action == 'GRANTED')]").exists());
    }

    @Test
    void exportIsAJsonFileWithConversationsOrdersAndProfile() throws Exception {
        mvc.perform(get("/api/me/data/export").header("Authorization", lanBearer))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(jsonPath("$.customer.id").value(lan.getId()))
                .andExpect(jsonPath("$.skinProfile.skinType").value("oily"))
                .andExpect(jsonPath("$.conversations.length()").value(2))
                .andExpect(jsonPath("$.conversations[0].messages[0].text").value("Da dầu dùng gì?"))
                .andExpect(jsonPath("$.orders.length()").value(2))
                .andExpect(jsonPath("$.orders[1].externalOrderId").value("SPX-PRIV-1"))
                // Người nhận của đơn sàn (V33) là dữ liệu của khách: có trong bản tải về; đơn web không có
                .andExpect(jsonPath("$.orders[1].recipient.phone").value("*******456"))
                .andExpect(jsonPath("$.orders[1].recipient.district").value("Quận 1"))
                .andExpect(jsonPath("$.orders[0].recipient").doesNotExist())
                .andExpect(jsonPath("$.orders[0].items[0].quantity").value(2))
                .andExpect(jsonPath("$.reminders").isArray());
    }

    @Test
    void needsLogin() throws Exception {
        mvc.perform(get("/api/me/data")).andExpect(status().isUnauthorized());
    }

    // ---------- tách liên kết ----------

    @Test
    void unlinkChannelHidesItsConversationsAndOrdersAndLogsWithdrawal() throws Exception {
        mvc.perform(delete("/api/me/identities/" + shopeeIdentity).header("Authorization", lanBearer))
                .andExpect(status().isNoContent());

        assertThat(count("SELECT count(*) FROM channel_identity WHERE id = ? AND customer_id IS NULL AND consent_at IS NULL",
                shopeeIdentity)).isEqualTo(1);
        mvc.perform(get("/api/me/data").header("Authorization", lanBearer))
                .andExpect(jsonPath("$.identities.length()").value(1))
                .andExpect(jsonPath("$.conversations").value(1))
                .andExpect(jsonPath("$.orders").value(1))
                .andExpect(jsonPath("$.consents[?(@.type == 'CHANNEL_LINK' && @.action == 'WITHDRAWN')]").exists());
    }

    @Test
    void webIdentityAndOtherPeoplesIdentitiesCannotBeUnlinked() throws Exception {
        mvc.perform(delete("/api/me/identities/" + webIdentity).header("Authorization", lanBearer))
                .andExpect(status().isConflict());
        mvc.perform(delete("/api/me/identities/" + maiIdentity).header("Authorization", lanBearer))
                .andExpect(status().isNotFound());
        assertThat(count("SELECT count(*) FROM channel_identity WHERE customer_id IS NOT NULL AND id IN (?, ?)",
                webIdentity, maiIdentity)).isEqualTo(2);
    }

    // ---------- xoá ----------

    @Test
    void wrongConfirmationChangesNothing() throws Exception {
        erase("nguoi-khac@example.com").andExpect(status().isBadRequest());
        erase("").andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM customer WHERE id = ?", lan.getId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM conversation WHERE customer_id = ?", lan.getId())).isEqualTo(1);
    }

    @Test
    void eraseDeletesPersonalDataAnonymizesOrdersAndKeepsOnlyAnonymousConsentLog() throws Exception {
        UUID ref = jdbc.queryForObject("SELECT privacy_ref FROM customer WHERE id = ?", UUID.class, lan.getId());
        // US-39: khách đã bật nhắc mua lại thì xoá tài khoản cũng ghi rút đồng ý REMINDER
        mvc.perform(put("/api/me/reminders/consent").header("Authorization", lanBearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());

        erase("  PRIVACY-LAN@example.com ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversations").value(2))
                .andExpect(jsonPath("$.ordersAnonymized").value(2))
                .andExpect(jsonPath("$.identities").value(2));

        long id = lan.getId();
        assertThat(count("SELECT count(*) FROM customer WHERE id = ?", id)).isZero();
        assertThat(count("SELECT count(*) FROM channel_identity WHERE customer_id = ? OR external_id = ?", id, BUYER)).isZero();
        assertThat(count("SELECT count(*) FROM skin_profile WHERE customer_id = ?", id)).isZero();
        assertThat(count("SELECT count(*) FROM skin_profile_allergy WHERE customer_id = ?", id)).isZero();
        assertThat(count("SELECT count(*) FROM conversation WHERE channel_user_id IN (?, ?)", "c" + id, BUYER)).isZero();
        assertThat(count("SELECT count(*) FROM otp_challenge WHERE email = ?", lan.getEmail())).isZero();
        assertThat(count("SELECT count(*) FROM link_code_attempt WHERE external_id = ?", BUYER)).isZero();
        // Đơn còn cho thống kê, không còn nối về người
        assertThat(count("SELECT count(*) FROM customer_order WHERE external_order_id = 'SPX-PRIV-1' "
                + "AND buyer_external_id IS NULL AND customer_id IS NULL AND recipient_name IS NULL "
                + "AND recipient_phone IS NULL AND recipient_province IS NULL AND recipient_district IS NULL")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM customer_order WHERE customer_id = ?", id)).isZero();
        // Log consent: chỉ mã ẩn danh, loại, hành động, thời điểm; mã không còn nối về khách nào
        List<String> log = jdbc.queryForList("SELECT consent_type || ':' || action FROM consent_log WHERE subject_ref = ? "
                + "ORDER BY occurred_at, id", String.class, ref);
        assertThat(log).contains("HEALTH_DATA:GRANTED", "PERSONAL_DATA:WITHDRAWN", "CHANNEL_LINK:WITHDRAWN",
                "HEALTH_DATA:WITHDRAWN", "REMINDER:GRANTED", "REMINDER:WITHDRAWN");
        assertThat(count("SELECT count(*) FROM purchase_reminder WHERE customer_id = ?", id)).isZero();
        assertThat(count("SELECT count(*) FROM customer WHERE privacy_ref = ?", ref)).isZero();
        // Dữ liệu của Mai còn nguyên
        assertThat(count("SELECT count(*) FROM conversation WHERE customer_id = ?", mai.getId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM customer_order WHERE customer_id = ?", mai.getId())).isEqualTo(1);
        // Token cũ không dùng được nữa
        mvc.perform(get("/api/me/data").header("Authorization", lanBearer)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", lanBearer)).andExpect(status().isUnauthorized());
    }
}
