package com.omniai.identity;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.LinkCodeChat;
import com.omniai.channel.shopee.ShopeeApiClient;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.channel.tiktok.TiktokTokenManager;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.customer.Customer;
import com.omniai.customer.CustomerRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-45.4: test chéo giữa các tính năng dữ liệu & danh tính (US-22 mã OMNI, US-26 mã đơn, US-23 lịch sử đơn, US-30 quyền
 * dữ liệu cá nhân, US-37 gợi ý liên kết). Mỗi tính năng đã có test riêng; ở đây kiểm chỗ chúng gặp nhau. Kịch bản đánh
 * số theo {@code docs/testcases/T-45.4.md}.
 */
@SpringBootTest(properties = {"omniai.sync.enabled=false", "omniai.rating.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = "omniai.internal.token=test-internal-token")
@Transactional
class DataIdentityCrossFlowIT {

    private static final String INTERNAL = "test-internal-token";
    private static final String ORDER_DETAIL = "/api/v2/order/get_order_detail";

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
    @Autowired
    LinkCodeChat linkCodeChat;
    @MockitoBean
    ShopeeApiClient shopeeApi;
    @MockitoBean
    TiktokShopClient tiktok;
    @MockitoBean
    TiktokTokenManager tiktokTokens;
    @MockitoBean
    BrainClient brainClient;

    private final JsonMapper json = JsonMapper.builder().build();
    private String tag;
    private Customer lan;
    private String lanBearer;
    private String spLan;
    private String ttLan;

    @BeforeEach
    void setUp() {
        reset(shopeeApi, tiktok, tiktokTokens);
        when(tiktokTokens.activeShopId()).thenReturn(Optional.of("tt-shop-1"));
        tag = UUID.randomUUID().toString().substring(0, 8);
        lan = newCustomer("cross-lan-" + tag + "@example.com");
        lanBearer = bearer(lan);
        // Shopee đã liên kết, TikTok cùng người nhận nhưng chưa liên kết: hub sẽ gợi ý.
        spLan = "8" + Math.abs(tag.hashCode() % 1_000_000);
        ttLan = "tt-lan-" + tag;
        order("SHOPEE", spLan, "SP1", "2026-11-01", "Nguyễn Thị Lan", "*******456", "TP. Hồ Chí Minh", "Quận 1");
        order("TIKTOK", ttLan, "TT1", "2026-11-04", "Nguyễn Thị Lan", "*******456", "TP. Hồ Chí Minh", "Quận 1");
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

    private long link(Customer c, String channel, String buyer) {
        return jdbc.queryForObject("INSERT INTO channel_identity (customer_id, channel, external_id, linked_by, confidence, "
                + "consent_at, created_at) VALUES (?, ?, ?, 'LINK_CODE', 1.0, now(), now()) RETURNING id", Long.class,
                c.getId(), channel, buyer);
    }

    private void order(String channel, String buyer, String id, String day, String name, String phone, String province,
                       String district) {
        jdbc.update("INSERT INTO customer_order (channel_code, external_order_id, buyer_external_id, status, total_amount, "
                + "created_at, recipient_name, recipient_phone, recipient_province, recipient_district) "
                + "VALUES (?, ?, ?, 'COMPLETED', 250000, ?::timestamptz, ?, ?, ?, ?)",
                channel, id + "-" + tag, buyer, day + "T10:00:00+07:00", name, phone, province, district);
    }

    private ResultActions me(String method, String path, String bearer) throws Exception {
        var req = switch (method) {
            case "POST" -> post(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content("{}"));
    }

    private long onlySuggestion(String bearer) throws Exception {
        String body = me("GET", "/api/me/link-suggestions", bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get(0).get("id").asLong();
    }

    private void confirmSuggestion(String bearer, long id) throws Exception {
        mvc.perform(post("/api/me/link-suggestions/" + id + "/confirm").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"consent\":true}"))
                .andExpect(status().isOk());
    }

    private long identityId(String channel, String buyer) {
        em.flush();
        return jdbc.queryForObject("SELECT id FROM channel_identity WHERE channel = ? AND external_id = ?", Long.class,
                channel, buyer);
    }

    private Long customerOfChat(ChannelType channel, String buyer) {
        return linkCodeChat.withCustomer(new CanonicalMessage(UUID.randomUUID().toString(), channel, buyer, null,
                channel.name().toLowerCase() + ":" + buyer, "Còn hàng không shop?", Instant.now(), Map.of())).customerId();
    }

    private int count(String sql, Object... args) {
        em.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String omniCode(String bearer) throws Exception {
        String body = me("POST", "/api/me/link-codes", bearer).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("code").asString();
    }

    /** Liên kết trọn luồng mã OMNI: lấy mã, người mua gõ trong chat (API nội bộ), khách xác nhận trên web. */
    private ResultActions linkByOmni(String bearer, String channel, String buyer) throws Exception {
        mvc.perform(post("/api/internal/link-codes/claim").header("X-Internal-Token", INTERNAL)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                                Map.of("channel", channel, "channelUserId", buyer, "code", omniCode(bearer)))))
                .andExpect(status().isOk());
        String body = me("GET", "/api/me/link-requests", bearer).andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).get(0).get("id").asLong();
        return mvc.perform(post("/api/me/link-requests/" + id + "/confirm").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"consent\":true}"));
    }

    // ---------- 1, 2: gợi ý → tải dữ liệu → gỡ liên kết ----------

    @Test
    void confirmedSuggestionIsExportedThenUnlinkHidesOrdersAndChatAndIsNotSuggestedAgain() throws Exception {
        link(lan, "SHOPEE", spLan);
        confirmSuggestion(lanBearer, onlySuggestion(lanBearer));

        // 1. Bản tải về có danh tính mới (gắn theo gợi ý), đơn TikTok kèm người nhận, và chính gợi ý đã trả lời.
        me("GET", "/api/me/data/export", lanBearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.identities[?(@.channel == 'TIKTOK')].linkedBy", hasItem("PROBABILISTIC_CONFIRMED")))
                .andExpect(jsonPath("$.orders[*].externalOrderId", hasItem("TT1-" + tag)))
                .andExpect(jsonPath("$.orders[?(@.channel == 'TIKTOK')].recipient.phone", hasItem("*******456")))
                .andExpect(jsonPath("$.linkSuggestions", hasSize(1)))
                .andExpect(jsonPath("$.linkSuggestions[0].channel").value("TIKTOK"))
                .andExpect(jsonPath("$.linkSuggestions[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$.linkSuggestions[0].reasons", hasItem("NAME_SAME")))
                .andExpect(jsonPath("$.linkSuggestions[0].decidedAt").isNotEmpty());
        assertThat(customerOfChat(ChannelType.TIKTOK, ttLan)).isEqualTo(lan.getId());

        // 2. Gỡ liên kết TikTok: đơn ẩn, chat sàn không còn nhận ra khách, consent rút, không gợi ý lại.
        me("DELETE", "/api/me/identities/" + identityId("TIKTOK", ttLan), lanBearer).andExpect(status().isNoContent());
        me("GET", "/api/me/orders", lanBearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.orders[*].externalOrderId", not(hasItem("TT1-" + tag))))
                .andExpect(jsonPath("$.orders[*].externalOrderId", hasItem("SP1-" + tag)));
        assertThat(customerOfChat(ChannelType.TIKTOK, ttLan)).isNull();
        assertThat(count("SELECT count(*) FROM consent_log WHERE consent_type = 'CHANNEL_LINK' AND action = 'WITHDRAWN' "
                + "AND subject_ref = (SELECT privacy_ref FROM customer WHERE id = ?)", lan.getId())).isEqualTo(1);
        me("GET", "/api/me/link-suggestions", lanBearer).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
    }

    @Test
    void exportOfRejectedSuggestionNeverRevealsTheOtherBuyer() throws Exception {
        link(lan, "SHOPEE", spLan);
        long id = onlySuggestion(lanBearer);
        me("POST", "/api/me/link-suggestions/" + id + "/reject", lanBearer).andExpect(status().isNoContent());

        // Gợi ý bị từ chối có thể là người khác: bản tải về chỉ ghi quyết định của khách, không ghi mã / đơn của người mua.
        me("GET", "/api/me/data/export", lanBearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.linkSuggestions[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.linkSuggestions[0].buyerExternalId").doesNotExist())
                .andExpect(content -> assertThat(content.getResponse().getContentAsString())
                        .doesNotContain(ttLan).doesNotContain("TT1-" + tag));
    }

    // ---------- 3: xoá tài khoản sau khi có gợi ý ----------

    @Test
    void eraseRemovesSuggestionsAndLinkedBuyerTraceAndOldTokenGets401Everywhere() throws Exception {
        link(lan, "SHOPEE", spLan);
        onlySuggestion(lanBearer); // tạo dòng PENDING

        mvc.perform(post("/api/me/data/erase").header("Authorization", lanBearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"confirmEmail\":\"" + lan.getEmail().toUpperCase() + "\"}")).andExpect(status().isOk());

        assertThat(count("SELECT count(*) FROM link_suggestion WHERE customer_id = ?", lan.getId())).isZero();
        assertThat(count("SELECT count(*) FROM customer_order WHERE external_order_id = ? AND buyer_external_id IS NULL "
                + "AND recipient_name IS NULL AND recipient_phone IS NULL", "SP1-" + tag)).isEqualTo(1);
        // Người mua TikTok chưa từng gắn với Lan: không phải dữ liệu của Lan, giữ nguyên.
        assertThat(count("SELECT count(*) FROM customer_order WHERE external_order_id = ? AND buyer_external_id = ?",
                "TT1-" + tag, ttLan)).isEqualTo(1);
        assertThat(customerOfChat(ChannelType.SHOPEE, spLan)).isNull();

        // 7. Token cũ: mọi API của khách đều 401, không 500.
        for (String[] call : List.of(new String[]{"GET", "/api/me"}, new String[]{"GET", "/api/me/orders"},
                new String[]{"GET", "/api/me/profile"}, new String[]{"GET", "/api/me/data"},
                new String[]{"GET", "/api/me/data/export"}, new String[]{"GET", "/api/me/link-requests"},
                new String[]{"POST", "/api/me/link-codes"}, new String[]{"GET", "/api/me/link-suggestions"},
                new String[]{"POST", "/api/me/link-suggestions/1/reject"})) {
            int code = me(call[0], call[1], lanBearer).andReturn().getResponse().getStatus();
            assertThat(code).as(call[0] + " " + call[1]).isEqualTo(401);
        }

        // Đăng ký lại cùng email: tài khoản mới, không thấy gì của tài khoản cũ.
        Customer again = newCustomer(lan.getEmail());
        String againBearer = bearer(again);
        me("GET", "/api/me/link-suggestions", againBearer).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
        me("GET", "/api/me/orders", againBearer).andExpect(status().isOk()).andExpect(jsonPath("$.orders", empty()));
    }

    // ---------- 4: gỡ liên kết rồi người khác liên kết lại ----------

    @Test
    void afterUnlinkAnotherCustomerCanLinkTheSameBuyerByOmniCode() throws Exception {
        linkByOmni(lanBearer, "SHOPEE", spLan).andExpect(status().isOk());
        me("DELETE", "/api/me/identities/" + identityId("SHOPEE", spLan), lanBearer).andExpect(status().isNoContent());

        Customer mai = newCustomer("cross-mai-" + tag + "@example.com");
        String maiBearer = bearer(mai);
        linkByOmni(maiBearer, "SHOPEE", spLan).andExpect(status().isOk());

        assertThat(count("SELECT count(*) FROM channel_identity WHERE channel = 'SHOPEE' AND external_id = ?", spLan))
                .isEqualTo(1);
        assertThat(customerOfChat(ChannelType.SHOPEE, spLan)).isEqualTo(mai.getId());
        me("GET", "/api/me/orders", maiBearer).andExpect(jsonPath("$.orders[*].externalOrderId", hasItem("SP1-" + tag)));
        me("GET", "/api/me/orders", lanBearer)
                .andExpect(jsonPath("$.orders[*].externalOrderId", not(hasItem("SP1-" + tag))));
        // Lan không thấy dữ liệu của người mua đó trong bản tải về nữa.
        me("GET", "/api/me/data/export", lanBearer)
                .andExpect(content -> assertThat(content.getResponse().getContentAsString()).doesNotContain("SP1-" + tag));
    }

    // ---------- 5: cùng người mua, mã OMNI rồi mã đơn của khách khác ----------

    @Test
    void orderClaimOfBuyerAlreadyLinkedByOmniIsRefused() throws Exception {
        linkByOmni(lanBearer, "SHOPEE", spLan).andExpect(status().isOk());

        String detail = json.writeValueAsString(Map.of("order_list", List.of(Map.of("order_sn", "SP1-" + tag,
                "buyer_user_id", Long.parseLong(spLan), "recipient_address", Map.of("name", "Lan", "phone",
                        "******456")))));
        when(shopeeApi.get(eq(ORDER_DETAIL), argThat(p -> p != null && ("SP1-" + tag).equals(p.get("order_sn_list")))))
                .thenReturn(json.readTree(detail));
        Customer mai = newCustomer("cross-mai2-" + tag + "@example.com");
        mvc.perform(post("/api/me/order-claims").header("Authorization", bearer(mai))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("channel", "SHOPEE",
                                "orderId", "SP1-" + tag, "phoneLast3", "456", "consent", true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("identity_already_linked"))
                .andExpect(jsonPath("$.detail", not(containsString(spLan))));

        assertThat(count("SELECT count(*) FROM channel_identity WHERE channel = 'SHOPEE' AND external_id = ?", spLan))
                .isEqualTo(1);
        assertThat(customerOfChat(ChannelType.SHOPEE, spLan)).isEqualTo(lan.getId());
    }
}
