package com.omniai.channel.web;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import com.omniai.identity.OtpSender;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-58.9 (decisions #108): khách vãng lai có id ổn định (cookie omniai_guest), widget tải lại tin cũ của chính mình,
 * khách đăng nhập xem và tự xoá từng hội thoại.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ChatHistoryApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    BrainClient brainClient;

    @MockitoBean
    OtpSender sender;

    private final JsonMapper json = JsonMapper.builder().build();

    private long conversation(String externalId, Long customerId) {
        Timestamp now = Timestamp.from(Instant.now());
        long id = jdbc.queryForObject("""
                INSERT INTO conversation (channel, external_id, channel_user_id, customer_id, started_at, last_message_at, message_count)
                VALUES ('WEB', ?, ?, ?, ?, ?, 3) RETURNING id""", Long.class, externalId, externalId, customerId, now, now);
        message(id, "IN", "Kem chống nắng cho da dầu?", "BOT", 1);
        message(id, "OUT", "Dạ bạn thử gel chống nắng nhé.", "BOT", 2);
        message(id, "OUT", "Em là Lan, em hỗ trợ thêm ạ.", "AGENT", 3);
        return id;
    }

    private void message(long conversationId, String direction, String text, String author, int order) {
        jdbc.update("""
                INSERT INTO conversation_message (conversation_id, direction, message_id, text, raw_text, blocked, handoff,
                    delivery_attempts, created_at, author)
                VALUES (?, ?, ?, ?, 'cau goc cua AI', false, false, 0, ?, ?)""",
                conversationId, direction, UUID.randomUUID().toString(), text,
                Timestamp.from(Instant.now().plusMillis(order)), author);
    }

    @Test
    void guestGetsStableCookieAndOnlyOwnHistory() throws Exception {
        MvcResult first = mvc.perform(get("/api/chat/history")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0)).andReturn();
        Cookie guest = first.getResponse().getCookie(GuestCookies.NAME);
        assertThat(guest).isNotNull();
        assertThat(first.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly").contains("SameSite=Lax");

        conversation("web:g" + guest.getValue(), null);
        mvc.perform(get("/api/chat/history").cookie(guest)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].from").value("user"))
                .andExpect(jsonPath("$[1].text").value("Dạ bạn thử gel chống nắng nhé."))
                .andExpect(jsonPath("$[2].agent").value(true))
                .andExpect(jsonPath("$[1].rawText").doesNotExist());
        // Cookie của người khác (UUID khác) không thấy gì; giá trị sai dạng bị bỏ qua.
        mvc.perform(get("/api/chat/history").cookie(new Cookie(GuestCookies.NAME, UUID.randomUUID().toString())))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/chat/history").cookie(new Cookie(GuestCookies.NAME, "web:c1")))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void customerSeesHistoryAndDeletesOnlyOwnConversation() throws Exception {
        String email = "hist-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        mvc.perform(post("/api/auth/otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"consent\":true}")).andExpect(status().isAccepted());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(sender, atLeastOnce()).send(eq(email), code.capture(), any());
        MvcResult login = mvc.perform(post("/api/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"code\":\"" + code.getValue() + "\"}")).andExpect(status().isOk()).andReturn();
        long customerId = json.readTree(login.getResponse().getContentAsString()).get("customer").get("id").asLong();
        String token = json.readTree(login.getResponse().getContentAsString()).get("token").asString();
        Cookie session = login.getResponse().getCookie("omniai_session");

        long mine = conversation("web:c" + customerId, customerId);
        long others = conversation("web:c999999" + customerId, null);

        mvc.perform(get("/api/chat/history").cookie(session)).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get("/api/me/conversations").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(mine));

        mvc.perform(delete("/api/me/conversations/" + others).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/me/conversations/" + mine).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation_message WHERE conversation_id = ?", Long.class, mine)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE id = ?", Long.class, others)).isEqualTo(1);
        mvc.perform(get("/api/chat/history").cookie(session)).andExpect(jsonPath("$.length()").value(0));
        jdbc.update("DELETE FROM conversation WHERE id = ?", others);
    }
}
