package com.omniai.identity;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.channel.shopee.ShopeeApiClient;
import com.omniai.channel.tiktok.TiktokModels;
import com.omniai.channel.tiktok.TiktokShopClient;
import com.omniai.channel.tiktok.TiktokTokenManager;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Constructor;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-26 (T-26.1): liên kết tài khoản sàn bằng mã đơn + 3 số cuối SĐT. Order API của sàn được mock ở tầng client
 * ({@link ShopeeApiClient}, {@link TiktokShopClient}), nên phần đọc JSON của 2 lookup cũng được kiểm.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, OtpAuthApiTest.ClockConfig.class})
@Transactional
class OrderClaimApiTest {

    private static final String SHOP = "tt-shop-1";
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
    OtpAuthApiTest.MutableClock clock;
    @MockitoBean
    ShopeeApiClient shopeeApi;
    @MockitoBean
    TiktokShopClient tiktok;
    @MockitoBean
    TiktokTokenManager tiktokTokens;
    @MockitoBean
    BrainClient brainClient;

    private final JsonMapper json = JsonMapper.builder().build();
    private Customer lan;
    private String lanBearer;

    @BeforeEach
    void setUp() {
        clock.reset();
        reset(shopeeApi, tiktok, tiktokTokens);
        when(tiktokTokens.activeShopId()).thenReturn(Optional.of(SHOP));
        lan = newCustomer("claim-lan@example.com");
        lanBearer = "Bearer " + tokens.issue(lan).token();
    }

    // ---------- helper ----------

    private Customer newCustomer(String email) {
        Customer c = new Customer();
        c.setEmail(email);
        return customers.saveAndFlush(c);
    }

    /** Shopee trả 1 đơn có người mua {@code buyer} và SĐT đã che {@code phone}. */
    private void shopeeHas(String orderSn, Object buyer, String phone) {
        String body = json.writeValueAsString(Map.of("order_list", List.of(Map.of("order_sn", orderSn,
                "buyer_user_id", buyer, "recipient_address", Map.of("name", "Lan", "phone", phone)))));
        when(shopeeApi.get(eq(ORDER_DETAIL), argThat(p -> p != null && orderSn.equals(p.get("order_sn_list")))))
                .thenReturn(json.readTree(body));
    }

    /** Shopee không có đơn: báo error_param như sàn thật. */
    private void shopeeMissing() throws Exception {
        Constructor<ShopeeApiClient.ShopeeApiException> c = ShopeeApiClient.ShopeeApiException.class
                .getDeclaredConstructor(String.class, String.class, boolean.class);
        c.setAccessible(true);
        when(shopeeApi.get(eq(ORDER_DETAIL), anyMap()))
                .thenThrow(c.newInstance("error_param", "The information you queried is not found.", false));
    }

    private ResultActions claim(String bearer, String channel, String orderId, String last3, Boolean consent)
            throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("channel", channel, "orderId", orderId,
                "phoneLast3", last3));
        if (consent != null) {
            body.put("consent", consent);
        }
        return mvc.perform(post("/api/me/order-claims").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private Map<String, Object> identity(String channel, String externalId) {
        em.flush();
        return jdbc.queryForMap("SELECT customer_id, linked_by, consent_at FROM channel_identity "
                + "WHERE channel = ? AND external_id = ?", channel, externalId);
    }

    private int count(String sql, Object... args) {
        em.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ---------- tiêu chí US-26 ----------

    @Test
    void shopeeOrderWithMatchingPhoneLinksBuyer() throws Exception {
        shopeeHas("2612ABCDEF0001", 556677, "*******456");

        claim(lanBearer, "SHOPEE", "2612ABCDEF0001", "456", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("SHOPEE"))
                .andExpect(jsonPath("$.channelUser").value(org.hamcrest.Matchers.not("556677")));

        Map<String, Object> linked = identity("SHOPEE", "556677");
        assertThat(((Number) linked.get("customer_id")).longValue()).isEqualTo(lan.getId());
        assertThat(linked.get("linked_by")).isEqualTo("ORDER_CLAIM");
        assertThat(linked.get("consent_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM consent_log l JOIN customer c ON c.privacy_ref = l.subject_ref "
                + "WHERE c.id = ? AND l.consent_type = 'CHANNEL_LINK' AND l.action = 'GRANTED'", lan.getId())).isEqualTo(1);
        verify(shopeeApi).get(eq(ORDER_DETAIL), argThat(p -> "buyer_user_id,recipient_address"
                .equals(p.get("response_optional_fields"))));
    }

    @Test
    void tiktokOrderWithMatchingPhoneLinksBuyer() throws Exception {
        when(tiktok.getOrders(SHOP, List.of("5770001"))).thenReturn(List.of(new TiktokModels.Order("5770001",
                "AWAITING_SHIPMENT", "tt-buyer-9", 1L, 1L, null, List.of(),
                new TiktokModels.RecipientAddress("Lan", "(+84)9***-**042", "", "VN"))));

        claim(lanBearer, "TIKTOK", "5770001", "042", true).andExpect(status().isOk());

        assertThat(((Number) identity("TIKTOK", "tt-buyer-9").get("customer_id")).longValue()).isEqualTo(lan.getId());
    }

    @Test
    void wrongPhoneOrUnknownOrderIsRejectedTheSameWay() throws Exception {
        shopeeHas("2612ABCDEF0002", 556678, "*******456");
        claim(lanBearer, "SHOPEE", "2612ABCDEF0002", "999", true)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("order_claim_invalid"))
                .andExpect(jsonPath("$.attemptsLeft").value(4));

        reset(shopeeApi);
        shopeeMissing();
        claim(lanBearer, "SHOPEE", "2612NOTEXIST01", "456", true)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("order_claim_invalid"))
                .andExpect(jsonPath("$.attemptsLeft").value(3));

        assertThat(count("SELECT count(*) FROM channel_identity WHERE external_id = '556678'")).isZero();
    }

    @Test
    void orderOfABuyerLinkedToSomeoneElseIsRefused() throws Exception {
        Customer mai = newCustomer("claim-mai@example.com");
        jdbc.update("INSERT INTO channel_identity (customer_id, channel, external_id, linked_by, confidence, consent_at, "
                + "created_at) VALUES (?, 'SHOPEE', '700700', 'LINK_CODE', 1.0, now(), now())", mai.getId());
        shopeeHas("2612ABCDEF0003", 700700, "*******123");

        claim(lanBearer, "SHOPEE", "2612ABCDEF0003", "123", true)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("identity_already_linked"));
        assertThat(((Number) identity("SHOPEE", "700700").get("customer_id")).longValue()).isEqualTo(mai.getId());
    }

    @Test
    void fiveWrongTriesLockForAnHour() throws Exception {
        shopeeHas("2612ABCDEF0004", 556679, "*******456");
        for (int i = 0; i < 5; i++) {
            claim(lanBearer, "SHOPEE", "2612ABCDEF0004", "000", true).andExpect(status().isNotFound());
        }
        // Khoá: kể cả SĐT đúng cũng không được, và không gọi sàn nữa
        reset(shopeeApi);
        claim(lanBearer, "SHOPEE", "2612ABCDEF0004", "456", true)
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("link_locked"))
                .andExpect(header().exists("Retry-After"));
        verify(shopeeApi, never()).get(any(), anyMap());

        clock.advance(Duration.ofMinutes(61));
        shopeeHas("2612ABCDEF0004", 556679, "*******456");
        claim(lanBearer, "SHOPEE", "2612ABCDEF0004", "456", true).andExpect(status().isOk());
    }

    @Test
    void unavailableMarketplaceIsNotCountedAsWrongTry() throws Exception {
        when(tiktokTokens.activeShopId()).thenReturn(Optional.empty());
        claim(lanBearer, "TIKTOK", "5770002", "042", true)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("order_lookup_unavailable"));
        assertThat(count("SELECT count(*) FROM order_claim_attempt WHERE customer_id = ?", lan.getId())).isZero();
    }

    @Test
    void needsConsentValidInputAndLogin() throws Exception {
        claim(lanBearer, "SHOPEE", "2612ABCDEF0005", "456", null).andExpect(status().isBadRequest());
        claim(lanBearer, "SHOPEE", "2612ABCDEF0005", "456", false).andExpect(status().isBadRequest());
        claim(lanBearer, "WEB", "x", "45a", true)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
        mvc.perform(post("/api/me/order-claims").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        verify(shopeeApi, never()).get(any(), anyMap());
    }
}
