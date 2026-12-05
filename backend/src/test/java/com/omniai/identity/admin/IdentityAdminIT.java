package com.omniai.identity.admin;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import com.omniai.identity.TokenService;
import com.omniai.order.MarketplaceOrder;
import com.omniai.order.MarketplaceOrder.Recipient;
import com.omniai.order.MarketplaceOrderService;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-38 (T-38.2), SRS UC-23: admin duyệt / bác gợi ý liên kết và tách liên kết sai, có nhật ký người làm. Dữ liệu như
 * {@code LinkSuggestionApiTest}: khách Lan đã liên kết Shopee; người mua TikTok {@code ttLan} giống Lan nên được gợi ý.
 * AC: "Given danh sách gợi ý, When admin tách 1 liên kết, Then dữ liệu 2 khách tách lại đúng; có log ai thao tác".
 */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.rating.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@Transactional
class IdentityAdminIT {

    private static final RequestPostProcessor ADMIN = httpBasic("admin", "admin");
    private static final String BASE = "/api/admin/identities";

    @Autowired
    MockMvc mvc;
    @Autowired
    CustomerRepository customers;
    @Autowired
    TokenService tokens;
    @Autowired
    MarketplaceOrderService orders;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EntityManager em;
    @MockitoBean
    BrainClient brainClient;

    private String tag;
    private Customer lan;
    private String lanBearer;
    private String ttLan;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        lan = newCustomer("admin-lan-" + tag + "@example.com");
        lanBearer = "Bearer " + tokens.issue(lan).token();
        String spLan = "sp-lan-" + tag;
        ttLan = "tt-lan-" + tag;
        link(lan, "SHOPEE", spLan);
        order("SHOPEE", spLan, "S1", 100, new Recipient("Nguyễn Thị Lan", "0901234456", "TP. Hồ Chí Minh", "Quận 1"));
        order("TIKTOK", ttLan, "T1", 200, new Recipient("Nguyễn Thị Lan", "*******456", "TP. Hồ Chí Minh", "Quận 1"));
    }

    // ---------- helper ----------

    private Customer newCustomer(String email) {
        Customer c = new Customer();
        c.setEmail(email);
        return customers.saveAndFlush(c);
    }

    private void link(Customer c, String channel, String buyer) {
        jdbc.update("INSERT INTO channel_identity (customer_id, channel, external_id, linked_by, confidence, consent_at, "
                + "created_at) VALUES (?, ?, ?, 'LINK_CODE', 1.0, now(), now())", c.getId(), channel, buyer);
    }

    private void order(String channel, String buyer, String id, long at, Recipient recipient) {
        orders.save(new MarketplaceOrder(channel, id + "-" + tag, buyer, "COMPLETED", 250_000,
                Instant.ofEpochSecond(1_700_000_000L + at), Instant.ofEpochSecond(1_700_000_000L + at),
                List.of(new MarketplaceOrder.Line("SKU-" + id, "Sữa rửa mặt", 250_000, 1)), recipient));
        em.flush();
    }

    private void conversation(String channel, String user, Long customerId) {
        jdbc.update("INSERT INTO conversation (channel, external_id, channel_user_id, customer_id, started_at, "
                + "last_message_at, message_count) VALUES (?, ?, ?, ?, now(), now(), 0)", channel, "cv-" + user, user,
                customerId);
    }

    private int count(String sql, Object... args) {
        em.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** Admin cho hub tính gợi ý của Lan, trả id gợi ý TikTok. */
    private long scanAndGetSuggestion() throws Exception {
        mvc.perform(post(BASE + "/customers/" + lan.getId() + "/scan").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions", hasSize(1)))
                .andExpect(jsonPath("$.suggestions[0].buyerExternalId").value(ttLan));
        return jdbc.queryForObject("SELECT id FROM link_suggestion WHERE customer_id = ? AND buyer_external_id = ?",
                Long.class, lan.getId(), ttLan);
    }

    private ResultActions note(String path, String note) throws Exception {
        return mvc.perform(post(path).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"" + note + "\"}"));
    }

    // ---------- duyệt / bác ----------

    @Test
    void approveMarksReviewedButNeverLinksWithoutCustomerConsent() throws Exception {
        long id = scanAndGetSuggestion();
        mvc.perform(get(BASE + "/suggestions").param("channel", "TIKTOK").param("size", "100").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", hasItem((int) id)));
        mvc.perform(get(BASE + "/suggestions/" + id).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestion.customer.email").value(lan.getEmail()))
                .andExpect(jsonPath("$.customerSide[?(@.channel == 'SHOPEE')].phone").value("*******456"))
                .andExpect(jsonPath("$.buyerSide.name").value("Nguyễn Thị Lan"));

        note(BASE + "/suggestions/" + id + "/approve", "Cùng tên, cùng quận")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review").value("APPROVED"))
                .andExpect(jsonPath("$.reviewedBy").value("admin"))
                .andExpect(jsonPath("$.status").value("PENDING"));

        // Không tự gộp: người mua TikTok vẫn chưa thuộc ai, khách thấy gợi ý kèm cờ shop đã kiểm.
        assertThat(count("SELECT count(*) FROM channel_identity WHERE external_id = ? AND customer_id IS NOT NULL", ttLan))
                .isZero();
        mvc.perform(get("/api/me/link-suggestions").header("Authorization", lanBearer))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].reviewed").value(true));

        // Đã duyệt thì không duyệt / bác lại được.
        note(BASE + "/suggestions/" + id + "/reject", "đổi ý").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("suggestion_decided"));
        mvc.perform(get(BASE + "/audit").param("customerId", String.valueOf(lan.getId())).with(ADMIN))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].action").value("APPROVE_SUGGESTION"))
                .andExpect(jsonPath("$.items[0].actor").value("admin"))
                .andExpect(jsonPath("$.items[0].after.review").value("APPROVED"))
                .andExpect(jsonPath("$.items[0].note").value("Cùng tên, cùng quận"));
    }

    @Test
    void rejectHidesSuggestionFromCustomerAndBlocksConfirm() throws Exception {
        long id = scanAndGetSuggestion();
        note(BASE + "/suggestions/" + id + "/reject", "Khác người").andExpect(status().isOk())
                .andExpect(jsonPath("$.review").value("REJECTED"));

        mvc.perform(get("/api/me/link-suggestions").header("Authorization", lanBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post("/api/me/link-suggestions/" + id + "/confirm").header("Authorization", lanBearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"consent\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/suggestions").param("view", "REJECTED").param("size", "100").with(ADMIN))
                .andExpect(jsonPath("$.items[*].id", hasItem((int) id)));
        mvc.perform(get(BASE + "/suggestions").param("view", "TO_REVIEW").param("size", "100").with(ADMIN))
                .andExpect(jsonPath("$.items[*].id", not(hasItem((int) id))));
    }

    // ---------- tách ----------

    @Test
    void unlinkAfterCustomerConfirmedSeparatesDataAndIsNotSuggestedAgain() throws Exception {
        long id = scanAndGetSuggestion();
        mvc.perform(post("/api/me/link-suggestions/" + id + "/confirm").header("Authorization", lanBearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"consent\":true}"))
                .andExpect(status().isOk());
        conversation("TIKTOK", ttLan, lan.getId());
        mvc.perform(get("/api/me/data").header("Authorization", lanBearer))
                .andExpect(jsonPath("$.identities.length()").value(2))
                .andExpect(jsonPath("$.orders").value(2))
                .andExpect(jsonPath("$.conversations").value(1));
        long identity = jdbc.queryForObject("SELECT id FROM channel_identity WHERE channel = 'TIKTOK' AND external_id = ?",
                Long.class, ttLan);

        mvc.perform(get(BASE + "/customers").param("q", "admin-lan-" + tag).with(ADMIN))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].linkedIdentities").value(2));
        mvc.perform(get(BASE + "/customers/" + lan.getId()).with(ADMIN))
                .andExpect(jsonPath("$.identities[?(@.externalId == '" + ttLan + "')].orderCount").value(1))
                .andExpect(jsonPath("$.identities[?(@.externalId == '" + ttLan + "')].linkedBy")
                        .value("PROBABILISTIC_CONFIRMED"));

        note(BASE + "/" + identity + "/unlink", "Khách báo không phải tài khoản của mình")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("UNLINK"))
                .andExpect(jsonPath("$.actor").value("admin"))
                .andExpect(jsonPath("$.customerId").value(lan.getId()))
                .andExpect(jsonPath("$.before.linkedBy").value("PROBABILISTIC_CONFIRMED"))
                .andExpect(jsonPath("$.after.customerId").doesNotExist());

        // Dữ liệu tách lại đúng: Lan còn Shopee, 1 đơn Shopee, hội thoại TikTok không còn thuộc Lan.
        mvc.perform(get("/api/me/data").header("Authorization", lanBearer))
                .andExpect(jsonPath("$.identities.length()").value(1))
                .andExpect(jsonPath("$.identities[*].channel", not(hasItem("TIKTOK"))))
                .andExpect(jsonPath("$.orders").value(1))
                .andExpect(jsonPath("$.conversations").value(0))
                .andExpect(jsonPath("$.consents[?(@.type == 'CHANNEL_LINK' && @.action == 'WITHDRAWN')]").exists());
        assertThat(count("SELECT count(*) FROM conversation WHERE channel_user_id = ? AND customer_id IS NULL", ttLan))
                .isEqualTo(1);
        // Không gợi ý lại cặp vừa tách.
        mvc.perform(get("/api/me/link-suggestions").header("Authorization", lanBearer))
                .andExpect(jsonPath("$", hasSize(0)));
        // Người mua TikTok giờ có thể liên kết với khách khác (ví dụ chủ thật của tài khoản).
        Customer real = newCustomer("admin-real-" + tag + "@example.com");
        link(real, "SHOPEE", "sp-real-" + tag);
        assertThat(count("SELECT count(*) FROM channel_identity WHERE id = ? AND customer_id IS NULL", identity)).isOne();

        // Tách lần 2: 409; danh tính WEB: 400; không có: 404.
        note(BASE + "/" + identity + "/unlink", "lại").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("not_linked"));
        long web = jdbc.queryForObject("SELECT coalesce(max(id), -1) FROM channel_identity WHERE customer_id = ? "
                + "AND channel = 'WEB'", Long.class, lan.getId());
        if (web > 0) {
            note(BASE + "/" + web + "/unlink", "x").andExpect(status().isBadRequest());
        }
        note(BASE + "/999999999/unlink", "x").andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/audit").param("customerId", String.valueOf(lan.getId())).with(ADMIN))
                .andExpect(jsonPath("$.items[0].action").value("UNLINK"))
                .andExpect(jsonPath("$.items[0].note").value("Khách báo không phải tài khoản của mình"));
    }

    // ---------- quyền, đầu vào ----------

    @Test
    void requiresAdminAndValidatesInput() throws Exception {
        mvc.perform(get(BASE + "/suggestions")).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/suggestions").header("Authorization", lanBearer)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/suggestions").param("view", "XX").with(ADMIN)).andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/suggestions").param("channel", "WEB").with(ADMIN)).andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/suggestions").param("size", "101").with(ADMIN)).andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/suggestions/999999999").with(ADMIN)).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/customers/999999999").with(ADMIN)).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/customers").param("q", "").with(ADMIN)).andExpect(jsonPath("$", hasSize(0)));
    }
}
