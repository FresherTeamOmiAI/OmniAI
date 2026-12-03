package com.omniai.identity;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-37 (T-37.4), SRS UC-11: gợi ý "có phải bạn cũng mua ở X?" cho khách đăng nhập web. Khách Lan đã liên kết tài
 * khoản Shopee; trên TikTok có 1 người mua cùng tên, cùng đuôi SĐT, cùng quận (nên gợi ý), 1 người chỉ trùng đuôi SĐT
 * (không gợi ý) và 1 người giống Lan nhưng đã thuộc khách khác (không gợi ý). Đơn đi qua {@link MarketplaceOrderService}
 * thật để có người nhận như dữ liệu sàn (V33).
 */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.rating.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@Transactional
class LinkSuggestionApiTest {

    private static final String SUGGESTIONS = "/api/me/link-suggestions";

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
    private String ttOther;
    private String ttTaken;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        lan = newCustomer("suggest-lan-" + tag + "@example.com");
        lanBearer = bearer(lan);
        String spLan = "sp-lan-" + tag;
        ttLan = "tt-lan-" + tag;
        ttOther = "tt-other-" + tag;
        ttTaken = "tt-taken-" + tag;

        link(lan, "SHOPEE", spLan, "LINK_CODE");
        order("SHOPEE", spLan, "S1", 100, new Recipient("Nguyễn Thị Lan", "0901234456", "TP. Hồ Chí Minh", "Quận 1"));
        order("TIKTOK", ttLan, "T1", 200,
                Recipient.of("Nguyen Thi Lan", "(+84)9***-**456", null, null, "12 Lê Lợi, Quận 1, Hồ Chí Minh, Việt Nam"));
        order("TIKTOK", ttOther, "T2", 300, new Recipient("Trần Văn Hùng", "*******456", "Hà Nội", "Cầu Giấy"));
        order("TIKTOK", ttTaken, "T3", 400, new Recipient("Nguyễn Thị Lan", "*******456", "TP. Hồ Chí Minh", "Quận 1"));
        link(newCustomer("suggest-other-" + tag + "@example.com"), "TIKTOK", ttTaken, "LINK_CODE");
    }

    // ---------- helper ----------

    private Customer newCustomer(String email) {
        Customer c = new Customer();
        c.setEmail(email);
        return customers.saveAndFlush(c);
    }

    private String bearer(Customer c) {
        return "Bearer " + tokens.issue(c).token();
    }

    private void link(Customer c, String channel, String buyer, String by) {
        jdbc.update("INSERT INTO channel_identity (customer_id, channel, external_id, linked_by, confidence, consent_at, "
                + "created_at) VALUES (?, ?, ?, ?, 1.0, now(), now())", c.getId(), channel, buyer, by);
    }

    private void order(String channel, String buyer, String id, long at, Recipient recipient) {
        orders.save(new MarketplaceOrder(channel, id + "-" + tag, buyer, "COMPLETED", 250_000,
                Instant.ofEpochSecond(1_700_000_000L + at), Instant.ofEpochSecond(1_700_000_000L + at),
                List.of(new MarketplaceOrder.Line("SKU-" + id, "Sữa rửa mặt", 250_000, 1)), recipient));
        em.flush();
    }

    private ResultActions list(String bearer) throws Exception {
        return mvc.perform(get(SUGGESTIONS).header("Authorization", bearer));
    }

    /** Id của gợi ý duy nhất Lan thấy. */
    private long onlySuggestionId() throws Exception {
        String body = list(lanBearer).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll("(?s).*\"id\":(\\d+).*", "$1"));
    }

    private ResultActions confirm(String bearer, long id, String body) throws Exception {
        return mvc.perform(post(SUGGESTIONS + "/" + id + "/confirm").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int count(String sql, Object... args) {
        em.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ---------- gợi ý ----------

    @Test
    void suggestsOnlySimilarUnlinkedBuyerAndNeverLinksByItself() throws Exception {
        int identitiesBefore = count("SELECT count(*) FROM channel_identity");

        String body = list(lanBearer).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].channel").value("TIKTOK"))
                .andExpect(jsonPath("$[0].orderCount").value(1))
                .andExpect(jsonPath("$[0].lastOrderAt").value("2023-11-14T22:16:40Z"))
                .andExpect(jsonPath("$[0].reasons", hasItems("NAME_SAME", "PHONE_TAIL_SAME", "DISTRICT_SAME")))
                .andReturn().getResponse().getContentAsString();
        double score = Double.parseDouble(body.replaceAll("(?s).*\"score\":([0-9.]+).*", "$1"));
        assertThat(score).isGreaterThanOrEqualTo(0.8);

        // Không lộ mã người mua sàn, tên hay SĐT người nhận cho web.
        assertThat(body).doesNotContain(ttLan).doesNotContain("Lan").doesNotContain("**456");
        // Không tự gộp: chưa có danh tính nào được gắn thêm.
        assertThat(count("SELECT count(*) FROM channel_identity")).isEqualTo(identitiesBefore);
        assertThat(count("SELECT count(*) FROM link_suggestion WHERE customer_id = ? AND status = 'PENDING'",
                lan.getId())).isEqualTo(1);

        // Gọi lại không tạo gợi ý trùng.
        assertThat(onlySuggestionId()).isEqualTo(Long.parseLong(body.replaceAll("(?s).*\"id\":(\\d+).*", "$1")));
        assertThat(count("SELECT count(*) FROM link_suggestion WHERE customer_id = ?", lan.getId())).isEqualTo(1);
    }

    @Test
    void customerWithoutLinkedChannelGetsNoSuggestion() throws Exception {
        list(bearer(newCustomer("suggest-new-" + tag + "@example.com")))
                .andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
    }

    @Test
    void needsLogin() throws Exception {
        mvc.perform(get(SUGGESTIONS)).andExpect(status().isUnauthorized());
    }

    // ---------- từ chối ----------

    @Test
    void rejectedSuggestionIsNotShownAgain() throws Exception {
        long id = onlySuggestionId();

        mvc.perform(post(SUGGESTIONS + "/" + id + "/reject").header("Authorization", lanBearer))
                .andExpect(status().isNoContent());

        list(lanBearer).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
        Map<String, Object> row = jdbc.queryForMap("SELECT status, decided_at FROM link_suggestion WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("REJECTED");
        assertThat(row.get("decided_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM channel_identity WHERE channel = 'TIKTOK' AND external_id = ?", ttLan))
                .isZero();
        // Đã trả lời rồi thì không trả lời lại được.
        mvc.perform(post(SUGGESTIONS + "/" + id + "/reject").header("Authorization", lanBearer))
                .andExpect(status().isNotFound());
    }

    // ---------- xác nhận ----------

    @Test
    void confirmLinksBuyerWithConsentAndShowsTheirOrders() throws Exception {
        long id = onlySuggestionId();
        int consentsBefore = count("SELECT count(*) FROM consent_log");

        confirm(lanBearer, id, "{}").andExpect(status().isBadRequest());
        confirm(lanBearer, id, "{\"consent\":false}").andExpect(status().isBadRequest());
        // Gợi ý của khách khác: như không tồn tại.
        confirm(bearer(newCustomer("suggest-x-" + tag + "@example.com")), id, "{\"consent\":true}")
                .andExpect(status().isNotFound());

        confirm(lanBearer, id, "{\"consent\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("TIKTOK"))
                .andExpect(jsonPath("$.linkedAt").isNotEmpty());

        Map<String, Object> identity = jdbc.queryForMap("SELECT customer_id, linked_by, confidence, consent_at "
                + "FROM channel_identity WHERE channel = 'TIKTOK' AND external_id = ?", ttLan);
        assertThat(((Number) identity.get("customer_id")).longValue()).isEqualTo(lan.getId());
        assertThat(identity.get("linked_by")).isEqualTo("PROBABILISTIC_CONFIRMED");
        assertThat(((Number) identity.get("confidence")).doubleValue()).isBetween(0.8, 1.0);
        assertThat(identity.get("consent_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM consent_log")).isEqualTo(consentsBefore + 1);
        assertThat(jdbc.queryForObject("SELECT status FROM link_suggestion WHERE id = ?", String.class, id))
                .isEqualTo("CONFIRMED");

        // Đơn TikTok của người mua vừa liên kết hiện trong lịch sử đơn của Lan; không còn gợi ý.
        mvc.perform(get("/api/me/orders").header("Authorization", lanBearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.orders[*].externalOrderId", hasItem("T1-" + tag)))
                .andExpect(jsonPath("$.orders[*].externalOrderId", not(hasItem("T2-" + tag))));
        list(lanBearer).andExpect(jsonPath("$", empty()));
        confirm(lanBearer, id, "{\"consent\":true}").andExpect(status().isNotFound());
    }

    @Test
    void confirmFailsWhenBuyerWasLinkedByAnotherCustomer() throws Exception {
        long id = onlySuggestionId();
        link(newCustomer("suggest-late-" + tag + "@example.com"), "TIKTOK", ttLan, "ORDER_CLAIM");

        confirm(lanBearer, id, "{\"consent\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("identity_already_linked"));
        list(lanBearer).andExpect(jsonPath("$", empty()));
    }

    @Test
    void confirmRescoresAndRefusesWhenDataChanged() throws Exception {
        long id = onlySuggestionId();
        // Người mua TikTok có đơn mới giao cho người khác ở Hà Nội: hồ sơ lấy người nhận mới nhất, điểm tụt.
        order("TIKTOK", ttLan, "T4", 500, new Recipient("Phạm Văn Tú", "*******789", "Hà Nội", "Ba Đình"));

        confirm(lanBearer, id, "{\"consent\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("suggestion_stale"));
        assertThat(count("SELECT count(*) FROM channel_identity WHERE channel = 'TIKTOK' AND external_id = ?", ttLan))
                .isZero();
    }
}
